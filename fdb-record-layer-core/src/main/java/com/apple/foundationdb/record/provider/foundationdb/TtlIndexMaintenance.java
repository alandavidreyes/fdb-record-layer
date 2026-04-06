/*
 * TtlIndexMaintenance.java
 *
 * This source file is part of the FoundationDB open source project
 *
 * Copyright 2015-2025 Apple Inc. and the FoundationDB project authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.apple.foundationdb.record.provider.foundationdb;

import com.apple.foundationdb.annotation.API;
import com.apple.foundationdb.async.MoreAsyncUtil;
import com.apple.foundationdb.record.RecordCoreException;
import com.apple.foundationdb.record.RecordMetaDataProvider;
import com.apple.foundationdb.record.logging.LogMessageKeys;
import com.apple.foundationdb.record.metadata.Index;
import com.apple.foundationdb.record.metadata.IndexOptions;
import com.apple.foundationdb.record.metadata.IndexTypes;
import com.apple.foundationdb.record.provider.foundationdb.keyspace.KeySpacePath;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Application-driven multi-transaction driver for {@link TtlExpireOperation}. Schedule {@link #expireRecordsAsync()}
 * periodically (for example from a timer or job queue).
 *
 * <p>
 * The expiration cutoff is computed once per {@link #expireRecordsAsync()} invocation as
 * {@code clockMillis - ttlSeconds * 1000}, where {@code ttlSeconds} is read from the index's
 * {@link IndexOptions#TTL_SECONDS_OPTION}.
 * </p>
 */
@API(API.Status.EXPERIMENTAL)
public class TtlIndexMaintenance implements AutoCloseable {
    public static final int DEFAULT_RECORDS_PER_TRANSACTION = 100;

    private final FDBDatabaseRunner runner;
    private final RecordMetaDataProvider metaData;
    private final KeySpacePath path;
    private final String indexName;
    private final int recordsPerTransaction;
    private final long throttleDelayMillis;
    @Nullable
    private final Integer maxTotalDeletes;
    private final boolean ownsRunner;

    protected TtlIndexMaintenance(@Nonnull FDBDatabaseRunner runner,
                                @Nonnull RecordMetaDataProvider metaData,
                                @Nonnull KeySpacePath path,
                                @Nonnull String indexName,
                                int recordsPerTransaction,
                                long throttleDelayMillis,
                                @Nullable Integer maxTotalDeletes,
                                boolean ownsRunner) {
        this.runner = runner;
        this.metaData = metaData;
        this.path = path;
        this.indexName = indexName;
        this.recordsPerTransaction = recordsPerTransaction;
        this.throttleDelayMillis = throttleDelayMillis;
        this.maxTotalDeletes = maxTotalDeletes;
        this.ownsRunner = ownsRunner;
    }

    /**
     * Delete expired records until the TTL index scan completes or {@link Builder#setMaxTotalDeletes(int)} is reached.
     *
     * @return a future that completes with the total number of records deleted across all transactions
     */
    @Nonnull
    public CompletableFuture<Integer> expireRecordsAsync() {
        return expireRecordsAsync(System.currentTimeMillis());
    }

    /**
     * Same as {@link #expireRecordsAsync()} but uses the supplied clock reading for the cutoff calculation (tests).
     */
    @Nonnull
    public CompletableFuture<Integer> expireRecordsAsync(long nowMillis) {
        final Index index = metaData.getRecordMetaData().getIndex(indexName);
        if (!IndexTypes.TTL.equals(index.getType())) {
            throw new RecordCoreException("Index is not a TTL index",
                    LogMessageKeys.INDEX_NAME, indexName,
                    LogMessageKeys.INDEX_TYPE, index.getType());
        }
        final String ttlOpt = index.getOption(IndexOptions.TTL_SECONDS_OPTION);
        if (ttlOpt == null) {
            throw new RecordCoreException("TTL index missing option " + IndexOptions.TTL_SECONDS_OPTION,
                    LogMessageKeys.INDEX_NAME, indexName);
        }
        final long ttlSeconds = Long.parseLong(ttlOpt);
        final long cutoffMillis = nowMillis - ttlSeconds * 1000L;
        return runBatches(null, 0, cutoffMillis);
    }

    @Nonnull
    private CompletableFuture<Integer> runBatches(@Nullable byte[] continuation, int totalDeleted, long cutoffMillis) {
        if (maxTotalDeletes != null && totalDeleted >= maxTotalDeletes) {
            return CompletableFuture.completedFuture(totalDeleted);
        }
        int batchLimit = recordsPerTransaction;
        if (maxTotalDeletes != null) {
            final int remaining = maxTotalDeletes - totalDeleted;
            if (remaining <= 0) {
                return CompletableFuture.completedFuture(totalDeleted);
            }
            batchLimit = Math.min(batchLimit, remaining);
        }
        final int limitForBatch = batchLimit;
        final byte[] cont = continuation;
        return runner.runAsync(ctx -> {
            final FDBRecordStore store = FDBRecordStore.newBuilder()
                    .setContext(ctx)
                    .setKeySpacePath(path)
                    .setMetaDataProvider(metaData)
                    .createOrOpen();
            return store.performIndexOperationAsync(indexName, new TtlExpireOperation(cutoffMillis, limitForBatch, cont))
                    .thenApply(TtlIndexMaintenance::requireTtlResult);
        }).thenCompose(result -> {
            final int newTotal = totalDeleted + result.getRecordsDeleted();
            if (maxTotalDeletes != null && newTotal >= maxTotalDeletes) {
                return CompletableFuture.completedFuture(newTotal);
            }
            if (result.getContinuation() == null) {
                return CompletableFuture.completedFuture(newTotal);
            }
            final CompletableFuture<Void> throttle = throttleDelayMillis > 0
                    ? MoreAsyncUtil.delayedFuture(throttleDelayMillis, TimeUnit.MILLISECONDS, runner.getScheduledExecutor())
                    : CompletableFuture.completedFuture(null);
            return throttle.thenCompose(ignore -> runBatches(result.getContinuation(), newTotal, cutoffMillis));
        });
    }

    @Nonnull
    private static TtlExpireResult requireTtlResult(@Nonnull IndexOperationResult result) {
        if (result instanceof TtlExpireResult) {
            return (TtlExpireResult) result;
        }
        throw new RecordCoreException("Unexpected index operation result for TTL expiration",
                LogMessageKeys.INDEX_OPERATION, result.getClass().getSimpleName());
    }

    @Override
    public void close() {
        if (ownsRunner) {
            runner.close();
        }
    }

    @Nonnull
    public static Builder newBuilder() {
        return new Builder();
    }

    /**
     * Builder for {@link TtlIndexMaintenance}.
     */
    public static class Builder {
        @Nullable
        private FDBDatabaseRunner runner;
        @Nullable
        private FDBDatabase database;
        @Nullable
        private RecordMetaDataProvider metaData;
        @Nullable
        private KeySpacePath path;
        @Nullable
        private String indexName;
        private int recordsPerTransaction = DEFAULT_RECORDS_PER_TRANSACTION;
        private long throttleDelayMillis;
        @Nullable
        private Integer maxTotalDeletes;

        @Nonnull
        public Builder setRunner(@Nonnull FDBDatabaseRunner runner) {
            this.runner = runner;
            this.database = null;
            return this;
        }

        @Nonnull
        public Builder setDatabase(@Nonnull FDBDatabase database) {
            this.database = database;
            this.runner = null;
            return this;
        }

        @Nonnull
        public Builder setMetaData(@Nonnull RecordMetaDataProvider metaData) {
            this.metaData = metaData;
            return this;
        }

        @Nonnull
        public Builder setKeySpacePath(@Nonnull KeySpacePath path) {
            this.path = path;
            return this;
        }

        @Nonnull
        public Builder setIndex(@Nonnull String indexName) {
            this.indexName = indexName;
            return this;
        }

        @Nonnull
        public Builder setRecordsPerTransaction(int recordsPerTransaction) {
            if (recordsPerTransaction <= 0) {
                throw new IllegalArgumentException("recordsPerTransaction must be positive");
            }
            this.recordsPerTransaction = recordsPerTransaction;
            return this;
        }

        /**
         * Delay between committed expiration transactions (throttling).
         */
        @Nonnull
        public Builder setThrottleDelayMillis(long throttleDelayMillis) {
            if (throttleDelayMillis < 0) {
                throw new IllegalArgumentException("throttleDelayMillis must be non-negative");
            }
            this.throttleDelayMillis = throttleDelayMillis;
            return this;
        }

        /**
         * Optional cap on total deletions for one {@link TtlIndexMaintenance#expireRecordsAsync()} run.
         */
        @Nonnull
        public Builder setMaxTotalDeletes(int maxTotalDeletes) {
            if (maxTotalDeletes <= 0) {
                throw new IllegalArgumentException("maxTotalDeletes must be positive");
            }
            this.maxTotalDeletes = maxTotalDeletes;
            return this;
        }

        @Nonnull
        public TtlIndexMaintenance build() {
            if (metaData == null) {
                throw new RecordCoreException("metaData is required");
            }
            if (path == null) {
                throw new RecordCoreException("keySpacePath is required");
            }
            if (indexName == null) {
                throw new RecordCoreException("index name is required");
            }
            final boolean owns;
            final FDBDatabaseRunner resolvedRunner;
            if (runner != null) {
                resolvedRunner = runner;
                owns = false;
            } else if (database != null) {
                resolvedRunner = database.newRunner();
                owns = true;
            } else {
                throw new RecordCoreException("database or runner is required");
            }
            return new TtlIndexMaintenance(resolvedRunner, metaData, path, indexName, recordsPerTransaction,
                    throttleDelayMillis, maxTotalDeletes, owns);
        }
    }
}

/*
 * TtlIndexMaintainer.java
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

package com.apple.foundationdb.record.provider.foundationdb.indexes;

import com.apple.foundationdb.annotation.API;
import com.apple.foundationdb.async.AsyncUtil;
import com.apple.foundationdb.record.ExecuteProperties;
import com.apple.foundationdb.record.IndexEntry;
import com.apple.foundationdb.record.IsolationLevel;
import com.apple.foundationdb.record.RecordCoreException;
import com.apple.foundationdb.record.RecordCursor;
import com.apple.foundationdb.record.ScanProperties;
import com.apple.foundationdb.record.TupleRange;
import com.apple.foundationdb.record.logging.KeyValueLogMessage;
import com.apple.foundationdb.record.logging.LogMessageKeys;
import com.apple.foundationdb.record.provider.foundationdb.IndexMaintainerState;
import com.apple.foundationdb.record.provider.foundationdb.IndexOperation;
import com.apple.foundationdb.record.provider.foundationdb.IndexOperationResult;
import com.apple.foundationdb.record.provider.foundationdb.TtlExpireOperation;
import com.apple.foundationdb.record.provider.foundationdb.TtlExpireResult;
import com.apple.foundationdb.tuple.Tuple;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Maintains a {@link com.apple.foundationdb.record.metadata.IndexTypes#TTL} index (same on-disk shape as a value index)
 * and supports {@link TtlExpireOperation} to delete expired records via the store's normal delete path.
 */
@API(API.Status.EXPERIMENTAL)
public class TtlIndexMaintainer extends ValueIndexMaintainer {
    private static final Logger LOGGER = LoggerFactory.getLogger(TtlIndexMaintainer.class);

    public TtlIndexMaintainer(@Nonnull IndexMaintainerState state) {
        super(state);
    }

    @Override
    @Nonnull
    public CompletableFuture<IndexOperationResult> performOperation(@Nonnull IndexOperation operation) {
        if (operation instanceof TtlExpireOperation) {
            return expireRecords((TtlExpireOperation) operation);
        }
        return super.performOperation(operation);
    }

    @Nonnull
    private CompletableFuture<IndexOperationResult> expireRecords(@Nonnull TtlExpireOperation op) {
        final long expireBefore = op.getExpireBeforeTimestampMillis();
        final int limit = op.getRecordLimit();
        final TupleRange range = TupleRange.between(null, Tuple.from(expireBefore));
        final ScanProperties scanProperties = new ScanProperties(ExecuteProperties.newBuilder()
                .setIsolationLevel(IsolationLevel.SERIALIZABLE)
                .build());
        final RecordCursor<IndexEntry> cursor = scan(range, op.getContinuation(), scanProperties);

        final AtomicInteger deleted = new AtomicInteger(0);
        final AtomicReference<byte[]> resumeContinuation = new AtomicReference<>();

        return AsyncUtil.whileTrue(() -> cursor.onNext().thenCompose(result -> {
            if (!result.hasNext()) {
                resumeContinuation.set(null);
                return AsyncUtil.READY_FALSE;
            }
            final IndexEntry entry = result.get();
            final long entryTimestamp = timestampFromKey(entry.getKey());
            if (entryTimestamp >= expireBefore) {
                LOGGER.warn(KeyValueLogMessage.of("TTL scan produced entry at or beyond expire-before bound; stopping",
                        LogMessageKeys.INDEX_NAME, state.index.getName(),
                        LogMessageKeys.INDEX_KEY, entry.getKey()));
                resumeContinuation.set(result.getContinuation().toBytes());
                return AsyncUtil.READY_FALSE;
            }
            final Tuple primaryKey = entry.getPrimaryKey();
            return state.store.deleteRecordAsync(primaryKey).thenApply(removed -> {
                if (Boolean.TRUE.equals(removed)) {
                    final int count = deleted.incrementAndGet();
                    if (count >= limit) {
                        resumeContinuation.set(result.getContinuation().toBytes());
                        return false;
                    }
                }
                return true;
            });
        }), getExecutor()).thenApply(ignore -> new TtlExpireResult(deleted.get(), resumeContinuation.get()));
    }

    private static long timestampFromKey(@Nonnull Tuple key) {
        if (key.size() < 1) {
            throw new RecordCoreException("TTL index key missing timestamp component");
        }
        final Object v = key.get(0);
        if (v instanceof Long) {
            return (Long) v;
        }
        if (v instanceof Integer) {
            return ((Integer) v).longValue();
        }
        throw new RecordCoreException("TTL index requires numeric timestamp as first key column",
                LogMessageKeys.INDEX_KEY, key);
    }
}

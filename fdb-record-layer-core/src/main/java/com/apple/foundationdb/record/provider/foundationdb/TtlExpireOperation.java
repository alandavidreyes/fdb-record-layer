/*
 * TtlExpireOperation.java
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

import javax.annotation.Nullable;

/**
 * Delete stored records in one transaction by scanning a {@link com.apple.foundationdb.record.metadata.IndexTypes#TTL}
 * index for entries whose first key column (wall-clock timestamp) is strictly less than {@link #getExpireBeforeTimestampMillis()}.
 *
 * <p>
 * Callers typically compute the cutoff as {@code System.currentTimeMillis() - ttlSeconds * 1000} using the index's
 * {@link com.apple.foundationdb.record.metadata.IndexOptions#TTL_SECONDS_OPTION} and pass it explicitly so all
 * deletions in the transaction use a consistent cutoff.
 * </p>
 */
@API(API.Status.EXPERIMENTAL)
public class TtlExpireOperation extends IndexOperation {
    private final long expireBeforeTimestampMillis;
    private final int recordLimit;
    @Nullable
    private final byte[] continuation;

    /**
     * Create a TTL expiration pass.
     *
     * @param expireBeforeTimestampMillis delete only records whose indexed timestamp is strictly less than this value (epoch millis)
     * @param recordLimit maximum number of records to delete in this transaction
     * @param continuation continuation from a prior {@link TtlExpireResult}, or {@code null} to start from the beginning
     */
    public TtlExpireOperation(long expireBeforeTimestampMillis, int recordLimit, @Nullable byte[] continuation) {
        if (recordLimit <= 0) {
            throw new IllegalArgumentException("recordLimit must be positive");
        }
        this.expireBeforeTimestampMillis = expireBeforeTimestampMillis;
        this.recordLimit = recordLimit;
        this.continuation = continuation;
    }

    public long getExpireBeforeTimestampMillis() {
        return expireBeforeTimestampMillis;
    }

    public int getRecordLimit() {
        return recordLimit;
    }

    @Nullable
    public byte[] getContinuation() {
        return continuation;
    }
}

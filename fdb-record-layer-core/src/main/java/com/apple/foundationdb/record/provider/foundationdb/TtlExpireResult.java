/*
 * TtlExpireResult.java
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
 * Result of {@link TtlExpireOperation}: how many records were removed and where to resume scanning.
 */
@API(API.Status.EXPERIMENTAL)
public class TtlExpireResult extends IndexOperationResult {
    private final int recordsDeleted;
    @Nullable
    private final byte[] continuation;

    public TtlExpireResult(int recordsDeleted, @Nullable byte[] continuation) {
        this.recordsDeleted = recordsDeleted;
        this.continuation = continuation;
    }

    /**
     * @return number of records successfully deleted in this transaction
     */
    public int getRecordsDeleted() {
        return recordsDeleted;
    }

    /**
     * @return serialized cursor continuation if more expired entries may remain; {@code null} if the scan completed
     */
    @Nullable
    public byte[] getContinuation() {
        return continuation;
    }
}

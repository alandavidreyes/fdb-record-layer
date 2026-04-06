/*
 * TtlIndexTest.java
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

import com.apple.foundationdb.record.IndexEntry;
import com.apple.foundationdb.record.IndexScanType;
import com.apple.foundationdb.record.RecordCursor;
import com.apple.foundationdb.record.ScanProperties;
import com.apple.foundationdb.record.TestRecords1Proto;
import com.apple.foundationdb.record.TupleRange;
import com.apple.foundationdb.record.metadata.Index;
import com.apple.foundationdb.record.metadata.IndexOptions;
import com.apple.foundationdb.record.metadata.IndexTypes;
import com.apple.foundationdb.tuple.Tuple;
import com.apple.test.Tags;
import com.google.common.collect.ImmutableMap;
import com.google.protobuf.Message;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static com.apple.foundationdb.record.metadata.Key.Expressions.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests for {@link com.apple.foundationdb.record.metadata.IndexTypes#TTL}.
 */
@Tag(Tags.RequiresFDB)
class TtlIndexTest extends FDBRecordStoreTestBase {

    private static final String TTL_INDEX_NAME = "MySimpleRecord$event_ttl";

    private FDBRecordStoreTestBase.RecordMetaDataHook ttlMetadataHook() {
        return metaData -> metaData.addIndex("MySimpleRecord", new Index(
                TTL_INDEX_NAME,
                field("event_timestamp"),
                IndexTypes.TTL,
                ImmutableMap.of(IndexOptions.TTL_SECONDS_OPTION, "60")));
    }

    @Test
    void ttlExpireDeletesOnlyRecordsOlderThanCutoff() throws Exception {
        try (FDBRecordContext context = openContext()) {
            openSimpleRecordStore(context, ttlMetadataHook());
            final long now = 10_000_000L;
            final long expireBefore = now - 60_000L;
            recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                    .setRecNo(1L)
                    .setEventTimestamp(now - 120_000L)
                    .setStrValueIndexed("a")
                    .build());
            recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                    .setRecNo(2L)
                    .setEventTimestamp(now - 30_000L)
                    .setStrValueIndexed("b")
                    .build());
            final TtlExpireResult result = (TtlExpireResult) recordStore.performIndexOperation(
                    TTL_INDEX_NAME,
                    new TtlExpireOperation(expireBefore, 100, null));
            assertEquals(1, result.getRecordsDeleted());
            assertNull(result.getContinuation());
            assertNull(recordStore.loadRecord(Tuple.from(1L)));
            assertNotNull(recordStore.loadRecord(Tuple.from(2L)));
        }
    }

    @Test
    void ttlExpireRespectsRecordLimitAndContinuation() throws Exception {
        try (FDBRecordContext context = openContext()) {
            openSimpleRecordStore(context, ttlMetadataHook());
            final long now = 20_000_000L;
            final long expireBefore = now - 60_000L;
            for (long i = 1; i <= 5; i++) {
                recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                        .setRecNo(i)
                        .setEventTimestamp(now - 120_000L)
                        .build());
            }
            TtlExpireResult first = (TtlExpireResult) recordStore.performIndexOperation(
                    TTL_INDEX_NAME,
                    new TtlExpireOperation(expireBefore, 2, null));
            assertEquals(2, first.getRecordsDeleted());
            assertNotNull(first.getContinuation());

            TtlExpireResult second = (TtlExpireResult) recordStore.performIndexOperation(
                    TTL_INDEX_NAME,
                    new TtlExpireOperation(expireBefore, 2, first.getContinuation()));
            assertEquals(2, second.getRecordsDeleted());

            TtlExpireResult third = (TtlExpireResult) recordStore.performIndexOperation(
                    TTL_INDEX_NAME,
                    new TtlExpireOperation(expireBefore, 10, second.getContinuation()));
            assertEquals(1, third.getRecordsDeleted());
            assertNull(third.getContinuation());

            assertNull(recordStore.loadRecord(Tuple.from(1L)));
            assertNull(recordStore.loadRecord(Tuple.from(5L)));
        }
    }

    @Test
    void ttlIndexMaintenanceRunsAcrossTransactions() throws Exception {
        final FDBRecordStoreTestBase.RecordMetaDataHook hook = ttlMetadataHook();
        try (FDBRecordContext context = openContext()) {
            openSimpleRecordStore(context, hook);
            final long now = 30_000_000L;
            for (long i = 1; i <= 7; i++) {
                recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                        .setRecNo(i)
                        .setEventTimestamp(now - 120_000L)
                        .build());
            }
        }
        try (TtlIndexMaintenance maintenance = TtlIndexMaintenance.newBuilder()
                .setDatabase(fdb)
                .setMetaData(simpleMetaData(hook))
                .setKeySpacePath(path)
                .setIndex(TTL_INDEX_NAME)
                .setRecordsPerTransaction(3)
                .build()) {
            final int deleted = maintenance.expireRecordsAsync(30_000_000L).join();
            assertEquals(7, deleted);
        }
        try (FDBRecordContext context = openContext()) {
            openSimpleRecordStore(context, hook);
            for (long i = 1; i <= 7; i++) {
                assertNull(recordStore.loadRecord(Tuple.from(i)));
            }
        }
    }

    @Test
    void ttlDeletionUpdatesOtherIndexes() throws Exception {
        try (FDBRecordContext context = openContext()) {
            openSimpleRecordStore(context, ttlMetadataHook());
            final long now = 40_000_000L;
            final long expireBefore = now - 60_000L;
            recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                    .setRecNo(1L)
                    .setEventTimestamp(now - 120_000L)
                    .setStrValueIndexed("keep-me")
                    .build());
            recordStore.performIndexOperation(
                    TTL_INDEX_NAME,
                    new TtlExpireOperation(expireBefore, 10, null));

            final AtomicInteger strIndexCount = new AtomicInteger();
            try (RecordCursor<FDBIndexedRecord<Message>> cursor =
                         recordStore.scanIndexRecords("MySimpleRecord$str_value_indexed")) {
                cursor.forEach(ignore -> strIndexCount.incrementAndGet()).join();
            }
            assertEquals(0, strIndexCount.get());
        }
    }

    @Test
    void ttlExpireNoRecords() throws Exception {
        try (FDBRecordContext context = openContext()) {
            openSimpleRecordStore(context, ttlMetadataHook());
            final long now = 50_000_000L;
            final long expireBefore = now - 60_000L;
            recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                    .setRecNo(1L)
                    .setEventTimestamp(now - 30_000L)
                    .build());
            final TtlExpireResult result = (TtlExpireResult) recordStore.performIndexOperation(
                    TTL_INDEX_NAME,
                    new TtlExpireOperation(expireBefore, 10, null));
            assertEquals(0, result.getRecordsDeleted());
            assertNull(result.getContinuation());
            assertNotNull(recordStore.loadRecord(Tuple.from(1L)));
        }
    }

    @Test
    void ttlIndexOrderedByTimestamp() throws Exception {
        try (FDBRecordContext context = openContext()) {
            openSimpleRecordStore(context, ttlMetadataHook());
            recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                    .setRecNo(1L)
                    .setEventTimestamp(100L)
                    .build());
            recordStore.saveRecord(TestRecords1Proto.MySimpleRecord.newBuilder()
                    .setRecNo(2L)
                    .setEventTimestamp(200L)
                    .build());
            final List<Long> timestamps = new ArrayList<>();
            final Index index = recordStore.getRecordMetaData().getIndex(TTL_INDEX_NAME);
            RecordCursor<IndexEntry> cursor = recordStore.scanIndex(
                    index, IndexScanType.BY_VALUE, TupleRange.ALL, null, ScanProperties.FORWARD_SCAN);
            cursor.forEach(entry -> timestamps.add((Long) entry.getKey().get(0))).join();
            assertEquals(List.of(100L, 200L), timestamps);
        }
    }
}

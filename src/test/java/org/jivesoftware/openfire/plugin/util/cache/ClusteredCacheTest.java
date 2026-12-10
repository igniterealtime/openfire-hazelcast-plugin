/*
 * Copyright (C) 2026 Ignite Realtime Foundation. All rights reserved.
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
package org.jivesoftware.openfire.plugin.util.cache;

import com.hazelcast.config.MapConfig;
import com.hazelcast.config.MaxSizePolicy;
import org.junit.Assert;
import org.junit.Test;

/**
 * Tests how {@link ClusteredCache} reports the limits of its Hazelcast map configuration in Openfire's terms.
 *
 * @author Guus der Kinderen
 */
public class ClusteredCacheTest
{
    /**
     * Verifies that a time to live of 0, with which Hazelcast never expires entries, is reported as Openfire's value
     * for that, -1.
     */
    @Test
    public void testZeroTimeToLiveIsReportedAsNoExpiry()
    {
        // Setup test fixture.
        final MapConfig config = new MapConfig("test").setTimeToLiveSeconds(0);
        final ClusteredCache<String, String> cache = new ClusteredCache<>("test", null, config);

        // Execute system under test.
        final long result = cache.getMaxLifetime();

        // Verify result.
        Assert.assertEquals("A time to live of 0 means that entries never expire, which Openfire expresses as -1.", -1, result);
    }

    /**
     * Verifies that a time to live of Integer.MAX_VALUE, with which Hazelcast never expires entries, is reported as
     * Openfire's value for that, -1.
     */
    @Test
    public void testMaximumTimeToLiveIsReportedAsNoExpiry()
    {
        // Setup test fixture.
        final MapConfig config = new MapConfig("test").setTimeToLiveSeconds(Integer.MAX_VALUE);
        final ClusteredCache<String, String> cache = new ClusteredCache<>("test", null, config);

        // Execute system under test.
        final long result = cache.getMaxLifetime();

        // Verify result.
        Assert.assertEquals("A time to live of Integer.MAX_VALUE means that entries never expire, which Openfire expresses as -1.", -1, result);
    }

    /**
     * Verifies that a time to live in seconds is reported in milliseconds.
     */
    @Test
    public void testTimeToLiveIsReportedInMilliseconds()
    {
        // Setup test fixture.
        final MapConfig config = new MapConfig("test").setTimeToLiveSeconds(3600);
        final ClusteredCache<String, String> cache = new ClusteredCache<>("test", null, config);

        // Execute system under test.
        final long result = cache.getMaxLifetime();

        // Verify result.
        Assert.assertEquals("A time to live of 3600 seconds should be reported as 3600000 milliseconds.", 3_600_000L, result);
    }

    /**
     * Verifies that a size limit of 2 TiB or more, in megabytes of used heap, is reported in bytes without overflowing.
     */
    @Test
    public void testLargeHeapSizeIsReportedWithoutOverflow()
    {
        // Setup test fixture.
        final MapConfig config = new MapConfig("test");
        config.getEvictionConfig().setMaxSizePolicy(MaxSizePolicy.USED_HEAP_SIZE).setSize(3 * 1024 * 1024); // 3 TiB
        final ClusteredCache<String, String> cache = new ClusteredCache<>("test", null, config);

        // Execute system under test.
        final long result = cache.getMaxCacheSize();

        // Verify result.
        Assert.assertEquals("A size limit of 3 TiB should be reported as that many bytes.", 3L * 1024 * 1024 * 1024 * 1024, result);
    }

    /**
     * Verifies that a size limit of Integer.MAX_VALUE, which the plugin uses for caches without a limit, is reported as
     * Openfire's value for that, -1.
     */
    @Test
    public void testMaximumSizeIsReportedAsNoLimit()
    {
        // Setup test fixture.
        final MapConfig config = new MapConfig("test");
        config.getEvictionConfig().setMaxSizePolicy(MaxSizePolicy.USED_HEAP_SIZE).setSize(Integer.MAX_VALUE);
        final ClusteredCache<String, String> cache = new ClusteredCache<>("test", null, config);

        // Execute system under test.
        final long result = cache.getMaxCacheSize();

        // Verify result.
        Assert.assertEquals("A size limit of Integer.MAX_VALUE means no limit, which Openfire expresses as -1.", -1, result);
    }
}

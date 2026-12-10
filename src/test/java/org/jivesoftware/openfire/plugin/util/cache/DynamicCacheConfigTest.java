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

import com.hazelcast.config.Config;
import com.hazelcast.config.EvictionPolicy;
import com.hazelcast.config.MapConfig;
import com.hazelcast.config.MaxSizePolicy;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.map.IMap;
import org.jivesoftware.util.cache.CacheFactory;
import org.junit.Assert;
import org.junit.Test;

/**
 * Tests the map configuration that {@link DynamicCacheConfig} creates for caches that have no static configuration.
 *
 * @author Guus der Kinderen
 */
public class DynamicCacheConfigTest
{
    /**
     * Verifies that a cache with a size limit gets an eviction policy, without which Hazelcast ignores the limit.
     */
    @Test
    public void testLimitedCacheEvicts()
    {
        // Setup test fixture.
        final long maxSizeInBytes = 10 * 1024 * 1024;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, true);

        // Verify result.
        Assert.assertEquals("A cache with a size limit should evict its least recently used entries.", EvictionPolicy.LRU, result.getEvictionConfig().getEvictionPolicy());
        Assert.assertEquals("The size limit should be measured as used heap.", MaxSizePolicy.USED_HEAP_SIZE, result.getEvictionConfig().getMaxSizePolicy());
        Assert.assertEquals("The size limit should be expressed in megabytes.", 10, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that a cache with a default size of its own in Openfire, but no size property, is limited to that size.
     */
    @Test
    public void testDefaultSizeLimitEvicts()
    {
        // Setup test fixture.
        final long maxSizeInBytes = 10 * 1024 * 1024;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, false);

        // Verify result.
        Assert.assertEquals("A cache with a default size of its own should evict its least recently used entries.", EvictionPolicy.LRU, result.getEvictionConfig().getEvictionPolicy());
        Assert.assertEquals("A cache with a default size of its own should be limited to that size, in megabytes.", 10, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that a cache that has only Openfire's fallback size, as a cache does when its size is set only after it
     * is created, does not evict entries.
     */
    @Test
    public void testFallbackSizeDoesNotEvict()
    {
        // Setup test fixture.
        final long maxSizeInBytes = CacheFactory.DEFAULT_MAX_CACHE_SIZE;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, false);

        // Verify result.
        Assert.assertEquals("A cache that has only the fallback size should not evict entries.", EvictionPolicy.NONE, result.getEvictionConfig().getEvictionPolicy());
        Assert.assertEquals("A cache that has only the fallback size should have the largest size that Hazelcast accepts.", Integer.MAX_VALUE, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that a size property equal to Openfire's fallback size is applied.
     */
    @Test
    public void testFallbackSizeFromPropertyEvicts()
    {
        // Setup test fixture.
        final long maxSizeInBytes = CacheFactory.DEFAULT_MAX_CACHE_SIZE;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, true);

        // Verify result.
        Assert.assertEquals("A size set by a property should be applied, also when it equals the fallback size.", EvictionPolicy.LRU, result.getEvictionConfig().getEvictionPolicy());
    }

    /**
     * Verifies that a size limit beyond what Hazelcast can express in megabytes becomes the largest size it accepts.
     */
    @Test
    public void testHugeSizeLimitIsClamped()
    {
        // Setup test fixture.
        final long maxSizeInBytes = Long.MAX_VALUE;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, true);

        // Verify result.
        Assert.assertEquals("A size limit beyond the int range of megabytes should become the largest size that Hazelcast accepts.", Integer.MAX_VALUE, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that a size of zero, with which Openfire keeps nothing in a cache, becomes the smallest limit that
     * Hazelcast can express, rather than no limit.
     */
    @Test
    public void testZeroSizeIsSmallestLimit()
    {
        // Setup test fixture.
        final long maxSizeInBytes = 0;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, true);

        // Verify result.
        Assert.assertEquals("A cache of size zero should evict its least recently used entries.", EvictionPolicy.LRU, result.getEvictionConfig().getEvictionPolicy());
        Assert.assertEquals("A cache of size zero should be limited to one megabyte, the smallest limit Hazelcast can express.", 1, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that entries of a cache with a negative lifetime, which in Openfire never expire, do not expire.
     */
    @Test
    public void testNegativeLifetimeNeverExpires()
    {
        // Setup test fixture.
        final long lifetimeInMilliseconds = -1;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", lifetimeInMilliseconds, -1, true);

        // Verify result.
        Assert.assertEquals("A negative lifetime should become a time to live of 0, with which Hazelcast never expires entries.", 0, result.getTimeToLiveSeconds());
    }

    /**
     * Verifies that entries of a cache with a lifetime of zero, which in Openfire never expire, do not expire.
     */
    @Test
    public void testZeroLifetimeNeverExpires()
    {
        // Setup test fixture.
        final long lifetimeInMilliseconds = 0;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", lifetimeInMilliseconds, -1, true);

        // Verify result.
        Assert.assertEquals("A lifetime of zero should become a time to live of 0, with which Hazelcast never expires entries.", 0, result.getTimeToLiveSeconds());
    }

    /**
     * Verifies that a lifetime of less than a second becomes one second, rather than a lifetime with which entries
     * never expire.
     */
    @Test
    public void testShortLifetimeIsRoundedUp()
    {
        // Setup test fixture.
        final long lifetimeInMilliseconds = 500;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", lifetimeInMilliseconds, -1, true);

        // Verify result.
        Assert.assertEquals("A lifetime of less than a second should become one second.", 1, result.getTimeToLiveSeconds());
    }

    /**
     * Verifies that a lifetime in seconds beyond the int range becomes Integer.MAX_VALUE, with which Hazelcast never
     * expires entries, rather than overflowing into a short lifetime.
     */
    @Test
    public void testHugeLifetimeIsClamped()
    {
        // Setup test fixture.
        final long lifetimeInMilliseconds = Long.MAX_VALUE;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", lifetimeInMilliseconds, -1, true);

        // Verify result.
        Assert.assertEquals("A lifetime in seconds beyond the int range should become Integer.MAX_VALUE rather than overflow.", Integer.MAX_VALUE, result.getTimeToLiveSeconds());
    }

    /**
     * Verifies that a cache without a size limit does not evict entries.
     */
    @Test
    public void testUnlimitedCacheDoesNotEvict()
    {
        // Setup test fixture.
        final long maxSizeInBytes = -1;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, true);

        // Verify result.
        Assert.assertEquals("A cache without a size limit should not evict entries.", EvictionPolicy.NONE, result.getEvictionConfig().getEvictionPolicy());
        Assert.assertEquals("A cache without a size limit should have the largest size that Hazelcast accepts.", Integer.MAX_VALUE, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that a size limit of more than 2 GiB is converted to megabytes without overflowing.
     */
    @Test
    public void testLargeSizeLimitIsKept()
    {
        // Setup test fixture.
        final long maxSizeInBytes = 4L * 1024 * 1024 * 1024;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, true);

        // Verify result.
        Assert.assertEquals("A size limit of 4 GiB should become 4096 megabytes.", 4096, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that a size limit below one megabyte becomes one megabyte, the smallest limit Hazelcast can express.
     */
    @Test
    public void testSmallSizeLimitIsRoundedUp()
    {
        // Setup test fixture.
        final long maxSizeInBytes = 256 * 1024;

        // Execute system under test.
        final MapConfig result = DynamicCacheConfig.create("test", -1, maxSizeInBytes, true);

        // Verify result.
        Assert.assertEquals("A size limit below one megabyte should become one megabyte.", 1, result.getEvictionConfig().getSize());
    }

    /**
     * Verifies that a Hazelcast map that uses the configuration of a cache with a size limit stays within that limit.
     */
    @Test
    public void testLimitedCacheStaysWithinLimit()
    {
        // Setup test fixture.
        final Config config = new Config();
        config.setClusterName("openfire-unit-test-" + System.nanoTime());
        config.getNetworkConfig().getJoin().getMulticastConfig().setEnabled(false);
        config.getNetworkConfig().getJoin().getAutoDetectionConfig().setEnabled(false);
        config.addMapConfig(DynamicCacheConfig.create("test", -1, 1024 * 1024, true));
        final HazelcastInstance hazelcast = Hazelcast.newHazelcastInstance(config);
        try {
            final IMap<Integer, byte[]> map = hazelcast.getMap("test");

            // Execute system under test.
            for (int i = 0; i < 2000; i++) {
                map.put(i, new byte[10_000]); // about 20 MB in total
            }

            // Verify result.
            Assert.assertTrue("A map limited to 1 MB should not hold 20 MB of entries, but holds " + map.size() + " of 2000 entries.", map.size() < 2000);
        } finally {
            hazelcast.shutdown();
        }
    }
}

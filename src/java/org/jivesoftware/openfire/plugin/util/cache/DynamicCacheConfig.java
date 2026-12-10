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

import com.hazelcast.config.EvictionPolicy;
import com.hazelcast.config.MapConfig;
import com.hazelcast.config.MaxSizePolicy;
import org.jivesoftware.util.cache.CacheFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates the Hazelcast map configuration for caches that have no static configuration.
 *
 * @author Guus der Kinderen
 */
final class DynamicCacheConfig
{
    private static final Logger logger = LoggerFactory.getLogger(DynamicCacheConfig.class);

    private DynamicCacheConfig() {}

    /**
     * Creates the Hazelcast map configuration for a cache that has no static configuration, from the limits that
     * Openfire defines for that cache.
     * <p>
     * A cache that has neither a size property nor a default size of its own in Openfire gets no size limit, rather
     * than Openfire's fallback size.
     *
     * @param name the name of the cache
     * @param openfireLifetimeInMilliseconds the maximum lifetime of a cache entry, or zero or a negative value for no limit
     * @param openfireMaxCacheSizeInBytes the maximum size of the cache on each node, or a negative value for no limit. Zero,
     *                                    with which Openfire keeps nothing in the cache, becomes the smallest limit
     *                                    that Hazelcast can express: one megabyte.
     * @param sizeFromProperty whether the size is set by a property, as {@link CacheFactory#hasMaxSizeFromProperty(String)} tells
     * @return the map configuration
     */
    static MapConfig create(final String name, final long openfireLifetimeInMilliseconds, long openfireMaxCacheSizeInBytes, final boolean sizeFromProperty) {
        // Code that creates a cache may set its size only afterwards (for example, to unlimited), which a dynamic config
        // cannot follow. Limiting such a cache to the fallback size could evict entries that it must keep. See issue #136.
        if (!sizeFromProperty && openfireMaxCacheSizeInBytes == CacheFactory.DEFAULT_MAX_CACHE_SIZE) {
            logger.debug("Cache {} has no size of its own: not limiting its size, rather than using the fallback size of {} bytes.", name, openfireMaxCacheSizeInBytes);
            openfireMaxCacheSizeInBytes = -1;
        }

        final MapConfig cacheConfig = new MapConfig(name);

        // Determine the time to live. Openfire's entries never expire with a lifetime of zero or less; Hazelcast's do with 0.
        // A positive lifetime is at least one second, as 0 would mean "forever". Lifetimes too long for an int (over 68 years)
        // become Integer.MAX_VALUE, with which Hazelcast never expires entries either.
        final int hazelcastLifetimeInSeconds = openfireLifetimeInMilliseconds <= 0 ? 0 : (int) Math.min(Math.max(openfireLifetimeInMilliseconds / 1000, 1), Integer.MAX_VALUE);
        cacheConfig.setTimeToLiveSeconds(hazelcastLifetimeInSeconds);

        // Determine the max cache size. Note that in Hazelcast the max cache size must be positive and is in megabytes.
        // Openfire's size of zero (keep nothing) cannot be expressed, and becomes one megabyte.
        cacheConfig.getEvictionConfig().setMaxSizePolicy(MaxSizePolicy.USED_HEAP_SIZE);
        if (openfireMaxCacheSizeInBytes < 0) {
            cacheConfig.getEvictionConfig().setSize(Integer.MAX_VALUE);
        } else {
            final long hazelcastMaxCacheSizeInMegaBytes = Math.max(openfireMaxCacheSizeInBytes / 1024 / 1024, 1);
            cacheConfig.getEvictionConfig().setSize((int) Math.min(hazelcastMaxCacheSizeInMegaBytes, Integer.MAX_VALUE));

            // Hazelcast ignores the size unless an eviction policy is set. Its default policy is NONE.
            cacheConfig.getEvictionConfig().setEvictionPolicy(EvictionPolicy.LRU);
        }
        return cacheConfig;
    }
}

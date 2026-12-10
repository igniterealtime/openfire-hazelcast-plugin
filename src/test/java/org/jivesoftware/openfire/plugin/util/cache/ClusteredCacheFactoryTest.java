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

import org.jivesoftware.openfire.XMPPServer;
import org.jivesoftware.openfire.cluster.ClusterManager;
import org.jivesoftware.openfire.container.PluginManager;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Tests {@link ClusteredCacheFactory}.
 *
 * @author Guus der Kinderen
 */
public class ClusteredCacheFactoryTest
{
    /**
     * Installs a mock server, which the plugin's system properties need when its classes are loaded.
     */
    @BeforeClass
    public static void setUpServer()
    {
        final XMPPServer server = mock(XMPPServer.class);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        XMPPServer.setInstance(server);
    }

    /**
     * Removes the mock server installed by {@link #setUpServer()}.
     */
    @AfterClass
    public static void tearDownServer()
    {
        XMPPServer.setInstance(null);
    }

    /**
     * Verifies that the left-cluster event is fired without the interrupt flag set when the thread is interrupted
     * (Openfire does not queue the event otherwise), that the flag is set again afterwards, and that the interrupt
     * still ends the wait for the event to be processed.
     */
    @Test
    public void testLeftClusterFiredWhenInterrupted()
    {
        // Setup test fixture.
        final AtomicReference<Boolean> interruptedWhenFired = new AtomicReference<>();
        try (final MockedStatic<ClusterManager> clusterManager = mockStatic(ClusterManager.class)) {
            clusterManager.when(ClusterManager::fireLeftCluster).then(invocation -> {
                interruptedWhenFired.set(Thread.currentThread().isInterrupted());
                return null;
            });
            Thread.currentThread().interrupt();

            // Execute system under test.
            final long start = System.nanoTime();
            ClusteredCacheFactory.fireLeftClusterAndWaitToComplete(Duration.ofSeconds(30));
            final Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            final boolean interruptedAfter = Thread.interrupted(); // also clears the flag for other tests

            // Verify result.
            Assert.assertEquals("The left-cluster event should have been fired without the interrupt flag set.", Boolean.FALSE, interruptedWhenFired.get());
            Assert.assertTrue("The interrupt flag should have been set again after the event was fired.", interruptedAfter);
            Assert.assertTrue("The interrupt should have ended the wait for the event to be processed, but it took " + elapsed, elapsed.compareTo(Duration.ofSeconds(10)) < 0);
        } finally {
            Thread.interrupted();
        }
    }
}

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

import com.hazelcast.cluster.Cluster;
import com.hazelcast.cluster.Member;
import com.hazelcast.core.HazelcastInstance;
import com.hazelcast.core.IExecutorService;
import com.hazelcast.core.MemberLeftException;
import com.hazelcast.map.IMap;
import com.hazelcast.spi.exception.TargetNotMemberException;
import org.jivesoftware.openfire.XMPPServer;
import org.jivesoftware.openfire.cluster.ClusterNodeInfo;
import org.jivesoftware.openfire.cluster.ClusterManager;
import org.jivesoftware.openfire.container.PluginManager;
import org.jivesoftware.openfire.plugin.util.cluster.HazelcastClusterNodeInfo;
import org.jivesoftware.util.cache.Cache;
import org.jivesoftware.util.cache.CacheFactory;
import org.jivesoftware.util.cache.ClusterTask;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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

    /**
     * Verifies that an asynchronous cluster task for a node that is not in the cluster fails with the
     * IllegalStateException that Openfire's CacheFactoryStrategy documents, and that Openfire's callers handle.
     */
    @Test
    public void testClusterTaskForMissingNodeThrowsIllegalState() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            setCluster(mockClusterWithMember("present"));
            try {
                // Execute system under test.
                final Throwable thrown = Assert.assertThrows("A cluster task for a node that is not in the cluster should fail.", RuntimeException.class,
                    () -> factory.doClusterTask(mock(ClusterTask.class), "missing".getBytes(StandardCharsets.UTF_8)));

                // Verify result.
                Assert.assertEquals("A cluster task for a node that is not in the cluster should fail with the exception that Openfire documents and handles.", IllegalStateException.class, thrown.getClass());
            } finally {
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that a synchronous cluster task for a node that is not in the cluster fails with the
     * IllegalStateException that Openfire's CacheFactoryStrategy documents, and that Openfire's callers handle.
     */
    @Test
    public void testSynchronousClusterTaskForMissingNodeThrowsIllegalState() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            setCluster(mockClusterWithMember("present"));
            try {
                // Execute system under test.
                final Throwable thrown = Assert.assertThrows("A synchronous cluster task for a node that is not in the cluster should fail.", RuntimeException.class,
                    () -> factory.doSynchronousClusterTask(mock(ClusterTask.class), "missing".getBytes(StandardCharsets.UTF_8)));

                // Verify result.
                Assert.assertEquals("A synchronous cluster task for a node that is not in the cluster should fail with the exception that Openfire documents and handles.", IllegalStateException.class, thrown.getClass());
            } finally {
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that an asynchronous cluster task for a node that left the cluster after it was looked up, which
     * Hazelcast reports at once, fails with the IllegalStateException that Openfire documents and handles.
     */
    @Test
    public void testClusterTaskForNodeThatLeftAfterLookupThrowsIllegalState() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            setCluster(mockClusterWithMember("present"));
            setHazelcast(mockHazelcastSubmittingTo(CompletableFuture.failedFuture(new TargetNotMemberException("present left"))));
            try {
                // Execute system under test.
                final Throwable thrown = Assert.assertThrows("A cluster task for a node that left the cluster after it was looked up should fail.", RuntimeException.class,
                    () -> factory.doClusterTask(mock(ClusterTask.class), "present".getBytes(StandardCharsets.UTF_8)));

                // Verify result.
                Assert.assertEquals("A cluster task for a node that left the cluster after it was looked up should fail with the exception that Openfire documents and handles.", IllegalStateException.class, thrown.getClass());
            } finally {
                setHazelcast(null);
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that an asynchronous cluster task that Hazelcast reports as failed at once, for a reason other than the
     * node having left the cluster, does not fail the call, as before.
     */
    @Test
    public void testClusterTaskOtherFailureDoesNotThrow() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            setCluster(mockClusterWithMember("present"));
            setHazelcast(mockHazelcastSubmittingTo(CompletableFuture.failedFuture(new RuntimeException("task failed"))));
            Throwable thrown = null;
            try {
                // Execute system under test.
                try {
                    factory.doClusterTask(mock(ClusterTask.class), "present".getBytes(StandardCharsets.UTF_8));
                } catch (final Throwable t) {
                    thrown = t;
                }

                // Verify result.
                Assert.assertNull("A cluster task that failed for a reason other than the node having left the cluster should not fail the call.", thrown);
            } finally {
                setHazelcast(null);
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that an asynchronous cluster task for a node that is still in the cluster returns without waiting for the
     * task to complete, so that the node leaving the cluster while the task runs cannot hold up the caller.
     */
    @Test(timeout = 10_000)
    public void testClusterTaskForNodeThatLeavesWhileRunningDoesNotWait() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            final CompletableFuture<Object> future = new CompletableFuture<>();
            setCluster(mockClusterWithMember("present"));
            setHazelcast(mockHazelcastSubmittingTo(future));
            try {
                // Execute system under test.
                factory.doClusterTask(mock(ClusterTask.class), "present".getBytes(StandardCharsets.UTF_8));
                final boolean doneWhenReturned = future.isDone();
                final boolean completed = future.completeExceptionally(new MemberLeftException("present left"));

                // Verify result.
                Assert.assertFalse("An asynchronous cluster task should return before the task completes.", doneWhenReturned);
                Assert.assertTrue("An asynchronous cluster task should leave its future for Hazelcast to complete, rather than complete or cancel it itself.", completed);
            } finally {
                setHazelcast(null);
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that a synchronous cluster task for a node that left the cluster while the task ran returns null, which
     * Openfire's callers expect for a task that failed, rather than throwing an exception that they do not handle.
     */
    @Test
    public void testSynchronousClusterTaskForNodeThatLeftReturnsNull() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            setCluster(mockClusterWithMember("present"));
            setHazelcast(mockHazelcastSubmittingTo(CompletableFuture.failedFuture(new MemberLeftException("present left"))));
            try {
                // Execute system under test.
                final Object result = factory.doSynchronousClusterTask(mock(ClusterTask.class), "present".getBytes(StandardCharsets.UTF_8));

                // Verify result.
                Assert.assertNull("A synchronous cluster task for a node that left the cluster while the task ran should return null.", result);
            } finally {
                setHazelcast(null);
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that a synchronous cluster task that fails for a reason other than the node having left the cluster
     * returns null, as before.
     */
    @Test
    public void testSynchronousClusterTaskOtherFailureReturnsNull() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            setCluster(mockClusterWithMember("present"));
            setHazelcast(mockHazelcastSubmittingTo(CompletableFuture.failedFuture(new RuntimeException("task failed"))));
            try {
                // Execute system under test.
                final Object result = factory.doSynchronousClusterTask(mock(ClusterTask.class), "present".getBytes(StandardCharsets.UTF_8));

                // Verify result.
                Assert.assertNull("A synchronous cluster task that failed for a reason other than the node having left the cluster should return null.", result);
            } finally {
                setHazelcast(null);
                setCluster(null);
            }
        }
    }

    /**
     * Creates a mock Hazelcast instance whose executor service answers every task submitted to a member with the given future.
     *
     * @param future the future to return for a submitted task
     * @return the mock Hazelcast instance
     */
    private static HazelcastInstance mockHazelcastSubmittingTo(final CompletableFuture<?> future)
    {
        final IExecutorService executor = mock(IExecutorService.class);
        doReturn(future).when(executor).submitToMember(any(Callable.class), any(Member.class));
        final HazelcastInstance hazelcast = mock(HazelcastInstance.class);
        when(hazelcast.getExecutorService(anyString())).thenReturn(executor);
        return hazelcast;
    }

    /**
     * Sets the Hazelcast instance that {@link ClusteredCacheFactory} uses, which it otherwise only obtains when clustering starts.
     *
     * @param hazelcast the instance to use, or null for none
     */
    private static void setHazelcast(final HazelcastInstance hazelcast) throws Exception
    {
        final Field field = ClusteredCacheFactory.class.getDeclaredField("hazelcast");
        field.setAccessible(true);
        field.set(null, hazelcast);
    }

    /**
     * Verifies that looking up a cluster node does not fail with a NullPointerException when clustering is stopped
     * while the lookup runs.
     */
    @Test
    public void testClusterNodeInfoWhenClusteringStopsDuringLookup() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            final Member member = mockMember("present");
            final Cluster cluster = mock(Cluster.class);
            when(cluster.getMembers()).then(invocation -> { setCluster(null); return Set.of(member); });
            setCluster(cluster);
            try {
                // Execute system under test.
                final ClusterNodeInfo result = factory.getClusterNodeInfo("present".getBytes(StandardCharsets.UTF_8));

                // Verify result.
                Assert.assertNotNull("The node that was found before clustering stopped should be described, without a NullPointerException.", result);
            } finally {
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that a synchronous cluster task for all members does not fail with a NullPointerException when
     * clustering is stopped while the members are selected.
     */
    @Test
    public void testSynchronousClusterTaskWhenClusteringStopsDuringSelection() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            final Member local = mockMember("local");
            final Cluster cluster = mock(Cluster.class);
            when(cluster.getLocalMember()).then(invocation -> { setCluster(null); return local; });
            when(cluster.getMembers()).thenReturn(Set.of(local));
            setCluster(cluster);
            try {
                // Execute system under test.
                final Collection<Object> result = factory.doSynchronousClusterTask(mock(ClusterTask.class), false);

                // Verify result.
                Assert.assertTrue("A task for the other members of a cluster with only the local member should have no results, without a NullPointerException.", result.isEmpty());
            } finally {
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that an asynchronous cluster task for all members does not fail with a NullPointerException when
     * clustering is stopped while the members are selected.
     */
    @Test
    public void testClusterTaskWhenClusteringStopsDuringSelection() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            final Member local = mockMember("local");
            final Cluster cluster = mock(Cluster.class);
            when(cluster.getLocalMember()).then(invocation -> { setCluster(null); return local; });
            when(cluster.getMembers()).thenReturn(Set.of(local));
            setCluster(cluster);
            try {
                // Execute system under test.
                factory.doClusterTask(mock(ClusterTask.class));

                // Verify result.
                verify(cluster, times(1).description("The members should have been selected from the cluster that was checked, without a NullPointerException.")).getMembers();
            } finally {
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that looking up the senior cluster member does not fail with a NullPointerException when clustering is
     * stopped while the lookup runs.
     */
    @Test
    public void testSeniorClusterMemberIDWhenClusteringStopsDuringLookup() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            final Member senior = mockMember("senior");
            final Cluster cluster = mock(Cluster.class);
            when(cluster.getMembers()).then(invocation -> { setCluster(null); return Set.of(senior); });
            setCluster(cluster);
            try {
                // Execute system under test.
                final byte[] result = factory.getSeniorClusterMemberID();

                // Verify result.
                Assert.assertArrayEquals("The senior member that was found before clustering stopped should be returned, without a NullPointerException.", "senior".getBytes(StandardCharsets.UTF_8), result);
            } finally {
                setCluster(null);
            }
        }
    }

    /**
     * Verifies that cache statistics are published to the Hazelcast instance that is running, and not to one that was
     * used before clustering was restarted.
     */
    @Test
    public void testCacheStatsPublishedToRunningInstanceAfterRestart() throws Exception
    {
        // Setup test fixture.
        try (final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(() -> CacheFactory.createLocalCache(anyString())).thenReturn(mock(Cache.class));
            final ClusteredCacheFactory factory = new ClusteredCacheFactory();
            final Cluster cluster = mock(Cluster.class);
            final Member local = mockMember("local");
            when(cluster.getLocalMember()).thenReturn(local);
            final IMap<Object, Object> oldMap = mock(IMap.class);
            final HazelcastInstance oldInstance = mock(HazelcastInstance.class);
            doReturn(oldMap).when(oldInstance).getMap(anyString());
            final IMap<Object, Object> newMap = mock(IMap.class);
            final HazelcastInstance newInstance = mock(HazelcastInstance.class);
            doReturn(newMap).when(newInstance).getMap(anyString());
            final Map<String, Cache> caches = Map.of("test-cache", mock(Cache.class));
            setCluster(cluster);
            setHazelcast(oldInstance);
            try {
                factory.updateCacheStats(caches);
                setHazelcast(newInstance); // as after clustering was stopped and started again

                // Execute system under test.
                factory.updateCacheStats(caches);

                // Verify result.
                verify(newMap, times(1).description("The statistics should have been published to the map of the running instance.")).put(any(), any());
                verify(oldMap, times(1).description("The statistics should have been published to the map of the earlier instance only while it was running.")).put(any(), any());
            } finally {
                setHazelcast(null);
                setCluster(null);
            }
        }
    }

    /**
     * Creates a mock cluster member with the given Openfire node ID.
     *
     * @param nodeId the Openfire node ID of the member
     * @return the mock member
     */
    private static Member mockMember(final String nodeId)
    {
        final Member member = mock(Member.class);
        when(member.getAttribute(HazelcastClusterNodeInfo.NODE_ID_ATTRIBUTE)).thenReturn(nodeId);
        when(member.getUuid()).thenReturn(UUID.randomUUID());
        when(member.getSocketAddress()).thenReturn(InetSocketAddress.createUnresolved("localhost", 5701));
        return member;
    }

    /**
     * Creates a mock cluster that has one member, with the given Openfire node ID.
     *
     * @param nodeId the Openfire node ID of the member
     * @return the mock cluster
     */
    private static Cluster mockClusterWithMember(final String nodeId)
    {
        final Member member = mock(Member.class);
        when(member.getAttribute(HazelcastClusterNodeInfo.NODE_ID_ATTRIBUTE)).thenReturn(nodeId);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(Set.of(member));
        return cluster;
    }

    /**
     * Sets the cluster that {@link ClusteredCacheFactory} uses, which it otherwise only obtains when clustering starts.
     *
     * @param cluster the cluster to use, or null for none
     */
    private static void setCluster(final Cluster cluster) throws Exception
    {
        final Field field = ClusteredCacheFactory.class.getDeclaredField("cluster");
        field.setAccessible(true);
        field.set(null, cluster);
    }
}

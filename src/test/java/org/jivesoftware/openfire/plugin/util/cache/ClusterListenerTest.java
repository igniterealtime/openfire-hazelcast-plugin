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
import com.hazelcast.cluster.MembershipEvent;
import com.hazelcast.core.LifecycleEvent;
import org.jivesoftware.openfire.XMPPServer;
import org.jivesoftware.openfire.cluster.ClusterManager;
import org.jivesoftware.openfire.cluster.ClusterNodeInfo;
import org.jivesoftware.openfire.cluster.NodeID;
import org.jivesoftware.openfire.container.PluginManager;
import org.jivesoftware.openfire.handler.PresenceUpdateHandler;
import org.jivesoftware.openfire.plugin.util.cluster.HazelcastClusterNodeInfo;
import org.jivesoftware.util.cache.CacheFactory;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

/**
 * Tests the handling of cluster events by {@link ClusterListener}.
 *
 * @author Guus der Kinderen
 */
public class ClusterListenerTest
{
    /**
     * Installs a mock server, which the plugin's system properties need when its classes are loaded.
     */
    @BeforeClass
    public static void setUpServer()
    {
        final XMPPServer server = mock(XMPPServer.class);
        final PluginManager pluginManager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(pluginManager);
        when(server.getPresenceUpdateHandler()).thenReturn(mock(PresenceUpdateHandler.class));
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
     * Verifies that a membership event that arrives before the listener is registered with the cluster is processed
     * once the listener is registered.
     */
    @Test
    public void testQueuedEventIsProcessedOnRegistration()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member joining = mockMember("joining", false);
        final Cluster cluster = mock(Cluster.class);
        final Set<Member> membersAtRegistration = new LinkedHashSet<>(List.of(local));
        when(cluster.getMembers()).thenReturn(membersAtRegistration);
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        listener.memberAdded(new MembershipEvent(cluster, joining, MembershipEvent.MEMBER_ADDED, new LinkedHashSet<>(List.of(local, joining))));

        // Execute system under test.
        listener.register(cluster);

        // Verify result.
        final boolean joiningMemberKnown = listener.getClusterNodesInfo().stream()
            .map(ClusterNodeInfo::getNodeID)
            .anyMatch(nodeID -> nodeID.equals(NodeID.getInstance("joining".getBytes(StandardCharsets.UTF_8))));
        Assert.assertTrue("The member that joined before the listener was registered should be known after registration, as the queued memberAdded event should have been processed.", joiningMemberKnown);
    }

    /**
     * Verifies that a membership event that arrives before the listener is registered with the cluster is not
     * processed while the listener is not yet registered.
     */
    @Test
    public void testQueuedEventIsNotProcessedBeforeRegistration()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member joining = mockMember("joining", false);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();

        // Execute system under test.
        listener.memberAdded(new MembershipEvent(cluster, joining, MembershipEvent.MEMBER_ADDED, new LinkedHashSet<>(List.of(local, joining))));

        // Verify result.
        Assert.assertTrue("No member should be known before the listener is registered with the cluster.", listener.getClusterNodesInfo().isEmpty());
    }

    /**
     * Verifies that events that arrive before the listener is registered with the cluster are processed in the order
     * in which they arrived.
     */
    @Test
    public void testQueuedEventsAreProcessedInOrder()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member leaving = mockMember("leaving", false);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        listener.memberAdded(new MembershipEvent(cluster, leaving, MembershipEvent.MEMBER_ADDED, new LinkedHashSet<>(List.of(local, leaving))));
        listener.memberRemoved(new MembershipEvent(cluster, leaving, MembershipEvent.MEMBER_REMOVED, new LinkedHashSet<>(List.of(local))));

        // Execute system under test.
        listener.register(cluster);

        // Verify result.
        final boolean leavingMemberKnown = listener.getClusterNodesInfo().stream()
            .map(ClusterNodeInfo::getNodeID)
            .anyMatch(nodeID -> nodeID.equals(NodeID.getInstance("leaving".getBytes(StandardCharsets.UTF_8))));
        Assert.assertFalse("A member that joined and then left before the listener was registered should not be known after registration, as its memberRemoved event should be processed after its memberAdded event.", leavingMemberKnown);
    }

    /**
     * Verifies that a queued event that cannot be processed does not prevent the processing of events queued after it.
     */
    @Test
    public void testFailingQueuedEventDoesNotStopLaterEvents()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member foreign = mockMember(null, false); // A member that does not publish an Openfire node ID.
        final Member joining = mockMember("joining", false);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        listener.memberAdded(new MembershipEvent(cluster, foreign, MembershipEvent.MEMBER_ADDED, new LinkedHashSet<>(List.of(local, foreign))));
        listener.memberAdded(new MembershipEvent(cluster, joining, MembershipEvent.MEMBER_ADDED, new LinkedHashSet<>(List.of(local, foreign, joining))));

        // Execute system under test.
        listener.register(cluster);

        // Verify result.
        final boolean joiningMemberKnown = listener.getClusterNodesInfo().stream()
            .map(ClusterNodeInfo::getNodeID)
            .anyMatch(nodeID -> nodeID.equals(NodeID.getInstance("joining".getBytes(StandardCharsets.UTF_8))));
        Assert.assertTrue("A member whose memberAdded event was queued after one that failed should be known after registration.", joiningMemberKnown);
    }

    /**
     * Verifies that a STARTED lifecycle event that arrives before the listener is registered with the cluster does not
     * make the node join the cluster when the listener is registered, as joining follows registration explicitly.
     */
    @Test(timeout = 10_000) // Joining would wait for Openfire's cluster event dispatcher, which does not run in this test.
    public void testQueuedStartedEventDoesNotJoin()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        listener.stateChanged(new LifecycleEvent(LifecycleEvent.LifecycleState.STARTED));

        // Execute system under test.
        listener.register(cluster);

        // Verify result.
        Assert.assertFalse("Registering should not make the node join the cluster because of a STARTED event that arrived before registration.", listener.isClusterMember());
    }

    /**
     * Verifies that the removal of another member, queued before this node joined the cluster, is processed without
     * telling Openfire that a node left the cluster, or that this node became the senior member, as Openfire was not
     * told yet that this node joined.
     */
    @Test
    public void testQueuedRemovalBeforeJoinDoesNotFireClusterEvents()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member leaving = mockMember("leaving", false);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        listener.memberAdded(new MembershipEvent(cluster, leaving, MembershipEvent.MEMBER_ADDED, new LinkedHashSet<>(List.of(local, leaving))));
        listener.memberRemoved(new MembershipEvent(cluster, leaving, MembershipEvent.MEMBER_REMOVED, new LinkedHashSet<>(List.of(local))));

        try (final MockedStatic<ClusterManager> clusterManager = mockStatic(ClusterManager.class)) {
            // Execute system under test.
            listener.register(cluster);

            // Verify result.
            final boolean leavingMemberKnown = listener.getClusterNodesInfo().stream()
                .map(ClusterNodeInfo::getNodeID)
                .anyMatch(nodeID -> nodeID.equals(NodeID.getInstance("leaving".getBytes(StandardCharsets.UTF_8))));
            Assert.assertFalse("The member that left should not be known after registration, as its queued memberRemoved event should have been processed.", leavingMemberKnown);
            clusterManager.verify(() -> ClusterManager.fireLeftCluster(any()), never().description("Openfire should not be told that another node left before it was told that this node joined."));
            clusterManager.verify(ClusterManager::fireMarkedAsSeniorClusterMember, never().description("Openfire should not be told that this node became the senior member before it was told that this node joined."));
        }
    }

    /**
     * Verifies that, after a join that failed once Openfire was told that this node joined is abandoned, the removal of
     * another member does not tell Openfire that a node left, as Openfire is being told that this node left the cluster.
     */
    @Test(timeout = 10_000)
    public void testAbandonedJoinDoesNotFireLeftClusterForOtherNodes()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member other = mockMember("other", false);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(other, local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        try (final MockedStatic<ClusterManager> clusterManager = mockStatic(ClusterManager.class);
             final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(CacheFactory::getPluginName).thenReturn(ClusteredCacheFactory.PLUGIN_NAME);
            cacheFactory.when(() -> CacheFactory.doClusterTask(any())).thenThrow(new IllegalStateException("Simulated failure to join."));
            listener.register(cluster);
            Assert.assertThrows("The join should fail, as informing the other nodes fails.", IllegalStateException.class, listener::joinCluster);

            when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local))); // the other node has left

            // Execute system under test.
            final boolean wasJoinedClusterFired = listener.abandonJoin();
            listener.memberRemoved(new MembershipEvent(cluster, other, MembershipEvent.MEMBER_REMOVED, new LinkedHashSet<>(List.of(local))));

            // Verify result.
            Assert.assertTrue("Abandoning the join should report that Openfire was told that this node joined, as the join failed only after that.", wasJoinedClusterFired);
            Assert.assertFalse("Abandoning the join a second time should not report that Openfire is to be told that this node left again.", listener.abandonJoin());
            clusterManager.verify(() -> ClusterManager.fireLeftCluster(any()), never().description("Openfire should not be told that another node left after the join of this node was abandoned."));
            clusterManager.verify(ClusterManager::fireMarkedAsSeniorClusterMember, never().description("Openfire should not be told that this node became the senior member after its join was abandoned."));
        }
    }

    /**
     * Verifies that another member that joins with the node ID of this node is not taken for this node: the cluster
     * node information of this node is not replaced by that of the other member.
     */
    @Test(timeout = 10_000)
    public void testJoiningMemberWithLocalNodeIdIsIgnored()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member duplicate = mockMember("local", false);
        when(duplicate.getAttribute(HazelcastClusterNodeInfo.HOST_NAME_ATTRIBUTE)).thenReturn("duplicate.example.org");
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        try (final MockedStatic<ClusterManager> clusterManager = mockStatic(ClusterManager.class);
             final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(CacheFactory::getPluginName).thenReturn(ClusteredCacheFactory.PLUGIN_NAME);
            listener.register(cluster);
            listener.joinCluster();
            final String expectedHostName = hostNameOf(listener, "local");

            // Execute system under test.
            listener.memberAdded(new MembershipEvent(cluster, duplicate, MembershipEvent.MEMBER_ADDED, new LinkedHashSet<>(List.of(local, duplicate))));

            // Verify result.
            Assert.assertEquals("The cluster node information of this node should not be replaced by that of another member that joined with its node ID.", expectedHostName, hostNameOf(listener, "local"));
        }
    }

    /**
     * Verifies that another member that leaves with the node ID of this node is not taken for this node: Openfire is
     * not told that the node with this node's ID left, and this node stays known in the list of cluster nodes.
     */
    @Test(timeout = 10_000)
    public void testLeavingMemberWithLocalNodeIdIsIgnored()
    {
        // Setup test fixture.
        final Member local = mockMember("local", true);
        final Member duplicate = mockMember("local", false);
        final Cluster cluster = mock(Cluster.class);
        when(cluster.getMembers()).thenReturn(new LinkedHashSet<>(List.of(local)));
        when(cluster.getLocalMember()).thenReturn(local);

        final ClusterListener listener = new ClusterListener();
        try (final MockedStatic<ClusterManager> clusterManager = mockStatic(ClusterManager.class);
             final MockedStatic<CacheFactory> cacheFactory = mockStatic(CacheFactory.class)) {
            cacheFactory.when(CacheFactory::getPluginName).thenReturn(ClusteredCacheFactory.PLUGIN_NAME);
            listener.register(cluster);
            listener.joinCluster();

            // Execute system under test.
            listener.memberRemoved(new MembershipEvent(cluster, duplicate, MembershipEvent.MEMBER_REMOVED, new LinkedHashSet<>(List.of(local))));

            // Verify result.
            Assert.assertNotNull("This node should still be known after another member with its node ID left.", hostNameOf(listener, "local"));
            clusterManager.verify(() -> ClusterManager.fireLeftCluster(any()), never().description("Openfire should not be told that the node with this node's ID left when another member with that ID leaves."));
        }
    }

    /**
     * Returns the host name in the cluster node information that a listener holds for a node.
     *
     * @param listener the listener that holds the cluster node information
     * @param nodeId the Openfire node ID of the node
     * @return the host name of the node, or null if the listener holds no information for it
     */
    private static String hostNameOf(final ClusterListener listener, final String nodeId)
    {
        final NodeID expected = NodeID.getInstance(nodeId.getBytes(StandardCharsets.UTF_8));
        return listener.getClusterNodesInfo().stream()
            .filter(info -> info.getNodeID().equals(expected))
            .map(ClusterNodeInfo::getHostName)
            .findFirst()
            .orElse(null);
    }

    /**
     * Creates a mock cluster member that carries the attributes that Openfire nodes publish.
     *
     * @param nodeId the Openfire node ID of the member, or null for a member that does not publish one
     * @param isLocal whether the member represents the local node
     * @return the mock member
     */
    private static Member mockMember(final String nodeId, final boolean isLocal)
    {
        final Member member = mock(Member.class);
        when(member.getUuid()).thenReturn(UUID.randomUUID());
        when(member.localMember()).thenReturn(isLocal);
        when(member.getAttribute(HazelcastClusterNodeInfo.NODE_ID_ATTRIBUTE)).thenReturn(nodeId);
        when(member.getAttribute(HazelcastClusterNodeInfo.HOST_NAME_ATTRIBUTE)).thenReturn(nodeId + ".example.org");
        when(member.getSocketAddress()).thenReturn(InetSocketAddress.createUnresolved(nodeId + ".example.org", 5701));
        return member;
    }
}

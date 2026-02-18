/*
 * Copyright (C) 1999-2009 Jive Software, 2024-2026 Ignite Realtime Foundation. All rights reserved.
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
import com.hazelcast.core.LifecycleEvent;
import com.hazelcast.core.LifecycleEvent.LifecycleState;
import com.hazelcast.core.LifecycleListener;
import com.hazelcast.cluster.Member;
import com.hazelcast.cluster.MembershipEvent;
import com.hazelcast.cluster.MembershipListener;
import org.jivesoftware.openfire.XMPPServer;
import org.jivesoftware.openfire.cluster.ClusterManager;
import org.jivesoftware.openfire.cluster.ClusterNodeInfo;
import org.jivesoftware.openfire.cluster.NodeID;
import org.jivesoftware.openfire.muc.cluster.NewClusterMemberJoinedTask;
import org.jivesoftware.openfire.plugin.util.cluster.HazelcastClusterNodeInfo;
import org.jivesoftware.util.cache.CacheFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ClusterListener reacts to membership changes in the cluster. It takes care of cleaning up the state
 * of the routing table and the sessions within it when a node which manages those sessions goes down.
 */
public class ClusterListener implements MembershipListener, LifecycleListener {

    private static final Logger logger = LoggerFactory.getLogger(ClusterListener.class);

    private boolean seniorClusterMember = false;

    /**
     * Completed when this listener is registered with the cluster. Events that arrive before then are queued as stages
     * that depend on this future.
     */
    private final CompletableFuture<Cluster> clusterFuture = new CompletableFuture<>();

    /**
     * The last of the queued events, to which the next event to be queued is chained, to keep events in order.
     */
    private CompletableFuture<Cluster> queuedEvents = clusterFuture;

    private Cluster cluster; // Must not be used until clusterFuture is done.
    private final Map<NodeID, ClusterNodeInfo> clusterNodesInfo = new ConcurrentHashMap<>();
    
    /**
     * Flag that indicates if the listener has done all clean up work when noticed that the
     * cluster has been stopped. This will force Openfire to wait until all clean
     * up (e.g. changing caches implementations) is done before destroying the plugin.
     */
    private boolean done = true;
    /**
     * Flag that indicates if we've joined a cluster or not
     */
    private boolean clusterMember = false;
    /**
     * Whether Openfire was told that this node joined the cluster, and not since then that it left.
     */
    private boolean joinedClusterFired = false;
    private boolean isSenior;

    synchronized void register(final Cluster cluster) {
        logger.info("Registering with cluster. Executing any queued events to complete Openfire cluster formation.");
        this.cluster = cluster;
        this.clusterNodesInfo.clear();

        for (final Member member : cluster.getMembers()) {
            final NodeID nodeID = ClusteredCacheFactory.getNodeID(member);
            final ClusterNodeInfo preexistingValue = clusterNodesInfo.put(nodeID, new HazelcastClusterNodeInfo(member, cluster.getClusterTime()));

            // Ensure that the cluster nodes have unique NodeID values.
            if (preexistingValue != null)
            {
                throw new IllegalStateException("Unable to register to the cluster. The cluster contains nodes (servers) with the same NodeID '" + nodeID + "'. Each cluster node MUST have a unique nodeID value. Check the configured NodeID value (e.g. in openfire.xml) and ensure that it's a unique value in the cluster.");
            }
        }

        // Runs the queued events, in the order in which they arrived.
        this.clusterFuture.complete(cluster);
    }

    synchronized void unregister() {
        logger.info("Unregistering with cluster. Cancelling any events to that where queued for completing Openfire cluster formation.");
        if (!this.clusterFuture.isDone()) {
            this.clusterFuture.cancel(true);
        }
    }

    /**
     * Queues the processing of an event until this listener is registered with the cluster. Must be called while
     * holding this instance's monitor.
     *
     * @param event the event, used for logging
     * @param processing the processing of the event
     */
    private void queue(final Object event, final Runnable processing) {
        queuedEvents = queuedEvents.thenApply(c -> {
            logger.debug("Processing queued event {}", event);
            try {
                processing.run();
            } catch (final RuntimeException e) {
                // Without this, the failure would also prevent the processing of all events queued after this one.
                logger.warn("Unable to process queued event {}", event, e);
            }
            return c;
        });
    }

    @SuppressWarnings("unchecked")
    private boolean isDone() {
        return done;
    }

    synchronized void joinCluster() {
        if (!isDone()) { // already joined
            return;
        }

        // Trigger events
        clusterMember = true;
        seniorClusterMember = isSeniorClusterMember();

        ClusterManager.fireJoinedCluster(false);
        joinedClusterFired = true;

        if (seniorClusterMember) {
            ClusterManager.fireMarkedAsSeniorClusterMember();
        }

        waitForClusterCacheToBeInstalled();

        // Let the other nodes know that we joined the cluster
        logger.debug("Done joining the cluster. Now proceed informing other nodes that we joined the cluster.");
        CacheFactory.doClusterTask(new NewClusterMemberJoinedTask());

        logger.info("Joined cluster. XMPPServer node={}, Hazelcast UUID={}, seniorClusterMember={}",
            new Object[]{ClusteredCacheFactory.getNodeID(cluster.getLocalMember()), cluster.getLocalMember().getUuid(), seniorClusterMember});
        done = false;
    }

    /**
     * Checks whether a member is another cluster member than the local one, that uses the node ID of the local node.
     *
     * @param member the member to check
     * @return true if the member is not the local member, but has the node ID of the local member
     */
    private boolean isOtherMemberWithLocalNodeID(final Member member) {
        return !member.localMember() && ClusteredCacheFactory.getNodeID(member).equals(ClusteredCacheFactory.getNodeID(cluster.getLocalMember()));
    }

    boolean isSeniorClusterMember() {
        // first cluster member is the oldest
        final Iterator<Member> members = cluster.getMembers().iterator();
        return members.next().getUuid().equals(cluster.getLocalMember().getUuid());
    }

    private synchronized void leaveCluster() {
        if (isDone()) { // not a cluster member
            return;
        }
        clusterMember = false;
        final boolean wasSeniorClusterMember = seniorClusterMember;
        seniorClusterMember = false;

        // Trigger event. Wait until the listeners have processed the event. Caches will be populated
        // again with local content.
        ClusterManager.fireLeftCluster();
        joinedClusterFired = false;

        if (!XMPPServer.getInstance().isShuttingDown()) {
            // Remove traces of directed presences sent from local entities to handlers that no longer exist
            // At this point c2s sessions are gone from the routing table so we can identify expired sessions
            XMPPServer.getInstance().getPresenceUpdateHandler().removedExpiredPresences();
        }
        logger.info("Left cluster. XMPPServer node={}, Hazelcast UUID={}, wasSeniorClusterMember={}",
            new Object[]{ClusteredCacheFactory.getNodeID(cluster.getLocalMember()), cluster.getLocalMember().getUuid(), wasSeniorClusterMember});
        done = true;
    }

    @Override
    public void memberAdded(final MembershipEvent event) {
        logger.info("Received a Hazelcast memberAdded event {}", event);

        synchronized (this) {
            if (!clusterFuture.isDone()) {
                logger.info("Queue memberAdded event until after cluster has been established.");
                queue(event, () -> memberAdded(event));
                return;
            }
        }

        if (isOtherMemberWithLocalNodeID(event.getMember())) {
            // Such a member normally refuses to join when it registers, and then leaves. It must not be taken for this node. See issue #124.
            logger.warn("Ignoring the cluster member {} that joined with the node ID of this node: {}. It normally leaves the cluster again, but not when it runs a version without the node ID check or when clusters merged after a split-brain. Each cluster node must have a unique node ID.", event.getMember().getUuid(), ClusteredCacheFactory.getNodeID(event.getMember()));
            return;
        }

        final boolean wasSenior = isSenior;
        isSenior = isSeniorClusterMember();
        // local member only
        final NodeID nodeID = ClusteredCacheFactory.getNodeID(event.getMember());
        if (event.getMember().localMember()) { // We left and re-joined the cluster
            joinCluster();

        } else {
            if (wasSenior && !isSenior) {
                logger.warn("Recovering from split-brain; firing leftCluster()/joinedCluster() events");
                ClusteredCacheFactory.fireLeftClusterAndWaitToComplete(Duration.ofSeconds(30));
                logger.debug("Firing joinedCluster() event");
                ClusterManager.fireJoinedCluster(false);

                try {
                    logger.debug("Postponing notification of other nodes for 30 seconds. This allows all local leave/join processing to be finished and local cache backups to be stabilized before receiving events from other nodes.");
                    Thread.sleep(30000L);
                } catch (InterruptedException e) {
                    logger.warn("30 Second wait was interrupted.", e);
                }

                // The following line was intended to wait until all local handling finishes before informing other
                // nodes. However that proved to be insufficient. Hence the 30 second default wait in the lines above.
                // TODO Instead of the 30 second wait, we should look (and then wait) for some trigger or event that signifies that local handling has completed and caches have stabilized.
                waitForClusterCacheToBeInstalled();

                // Let the other nodes know that we joined the cluster
                logger.debug("Done joining the cluster in split brain recovery. Now proceed informing other nodes that we joined the cluster.");
                CacheFactory.doClusterTask(new NewClusterMemberJoinedTask());
            }
        }
        clusterNodesInfo.put(nodeID,
                new HazelcastClusterNodeInfo(event.getMember(), cluster.getClusterTime()));
    }

    /**
     * Blocks the current thread until the cluster cache is guaranteed to support clustering. This is especially useful
     * for executing cluster tasks immediately after joining. If this wait is not performed, the cache factory may still
     * be using the 'default' strategy instead of the 'hazelcast' strategy, which leads to cluster tasks being silently
     * discarded.
     *
     * The method will keep trying this for 10 minutes. After that the thread is released regardless of the result.
     *
     * @return Boolean indicating whether the clustered cache was actually observed to be installed.
     */
    private boolean waitForClusterCacheToBeInstalled() {
        boolean failed = false;
        if (!ClusteredCacheFactory.PLUGIN_NAME.equals(CacheFactory.getPluginName())) {
            logger.debug("This node now joined a cluster, but the cache factory has not been swapped to '{}' yet. Waiting for that to happen.", ClusteredCacheFactory.PLUGIN_NAME);
            final Instant deadLine = Instant.now().plus(Duration.ofMinutes(10));
            while (!ClusteredCacheFactory.PLUGIN_NAME.equals(CacheFactory.getPluginName()) && deadLine.isAfter(Instant.now())) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    logger.trace("Thread was interrupted while waiting for cache strategy to change.");
                    failed = true;
                    break;
                }
            }
            if (!failed && !ClusteredCacheFactory.PLUGIN_NAME.equals(CacheFactory.getPluginName())) {
                failed = true;
                logger.warn("Cache factory was not swapped to '{}', but still remains '{}' after a 10 minute wait. Cluster join is not guaranteed to have completed.", ClusteredCacheFactory.PLUGIN_NAME, CacheFactory.getPluginName());
            }
            if (!failed) {
                logger.debug("Cache factory has been swapped to '{}'. Cluster join is considered complete.", ClusteredCacheFactory.PLUGIN_NAME);
            }
        }

        return !failed;
    }

    @Override
    public void memberRemoved(final MembershipEvent event) {
        logger.info("Received a Hazelcast memberRemoved event {}", event);

        synchronized (this) {
            if (!clusterFuture.isDone()) {
                logger.info("Queue memberRemoved event until after cluster has been established.");
                queue(event, () -> memberRemoved(event));
                return;
            }
        }

        if (isOtherMemberWithLocalNodeID(event.getMember())) {
            // Openfire must not be told that the node with this node's ID left. See issue #124.
            logger.debug("Ignoring the removal of the cluster member {} that had the node ID of this node: {}.", event.getMember().getUuid(), ClusteredCacheFactory.getNodeID(event.getMember()));
            return;
        }

        isSenior = isSeniorClusterMember();
        final NodeID nodeID = ClusteredCacheFactory.getNodeID(event.getMember());

        if (event.getMember().localMember()) {
            logger.info("Leaving cluster: " + nodeID);
            // This node may have realized that it got kicked out of the cluster
            leaveCluster();
        } else {
            final boolean firedLeftCluster;
            synchronized (this) {
                // Under the monitor, so that a join that is abandoned (see #abandonJoin()) cannot change the membership in between.
                if (!clusterMember) {
                    // Openfire was not told that this node joined (for example, when this event was queued before the join), so it
                    // is not told that another node left either. See issue #138.
                    logger.debug("Not firing left-cluster for node {}, as this node is not a member of the cluster.", nodeID);
                    firedLeftCluster = false;
                } else {
                    // Trigger event that a node left the cluster
                    ClusterManager.fireLeftCluster(nodeID.toByteArray());

                    if (!seniorClusterMember && isSeniorClusterMember()) {
                        seniorClusterMember = true;
                        ClusterManager.fireMarkedAsSeniorClusterMember();
                    }
                    firedLeftCluster = true;
                }
            }

            if (firedLeftCluster) {
                // Remove traces of directed presences sent from local entities to handlers that no longer exist.
                // At this point c2s sessions are gone from the routing table so we can identify expired sessions
                XMPPServer.getInstance().getPresenceUpdateHandler().removedExpiredPresences();
            }
        }
        // Delete nodeID instance (release from memory)
        NodeID.deleteInstance(nodeID.toByteArray());
        clusterNodesInfo.remove(nodeID);
    }
    
    @SuppressWarnings("WeakerAccess")
    public List<ClusterNodeInfo> getClusterNodesInfo() {
        return new ArrayList<>(clusterNodesInfo.values());
    }

    @Override
    public void stateChanged(final LifecycleEvent event) {
        logger.info("Received a Hazelcast stateChanged event {}", event);

        synchronized (this) {
            if (!clusterFuture.isDone()) {
                if (event.getState().equals(LifecycleState.STARTED)) {
                    // The node joins through an explicit call after registering, so that a failure to join makes starting clustering fail. See issue #138.
                    logger.debug("Ignoring LifecycleEvent {} that arrived before registration with the cluster: joining follows registration.", event);
                    return;
                }
                logger.info("Queue LifecycleEvent event until after cluster has been established.");
                queue(event, () -> stateChanged(event));
                return;
            }
        }

        if (event.getState().equals(LifecycleState.SHUTDOWN)) {
            leaveCluster();
        } else if (event.getState().equals(LifecycleState.STARTED)) {
            joinCluster();
        }
    }
    boolean isClusterMember() {
        return clusterMember;
    }

    /**
     * Gives up the membership of a join that failed: from now on, this listener no longer considers this node a member
     * of the cluster, and does not tell Openfire about other nodes leaving it. The caller is to tell Openfire that this
     * node left, if this returns true.
     *
     * @return true if Openfire was told that this node joined the cluster, and not since then that it left
     */
    synchronized boolean abandonJoin() {
        final boolean wasJoinedClusterFired = joinedClusterFired;
        logger.debug("Abandoning the join of the cluster [clusterMember={}, joinedClusterFired={}]", clusterMember, joinedClusterFired);
        clusterMember = false;
        seniorClusterMember = false;
        joinedClusterFired = false;
        return wasJoinedClusterFired;
    }
}

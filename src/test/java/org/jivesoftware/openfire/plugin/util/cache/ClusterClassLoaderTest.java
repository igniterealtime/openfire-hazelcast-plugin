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
import org.jivesoftware.openfire.container.Plugin;
import org.jivesoftware.openfire.container.PluginClassLoader;
import org.jivesoftware.openfire.container.PluginManager;
import org.jivesoftware.openfire.plugin.HazelcastPlugin;
import org.jivesoftware.util.JiveGlobals;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests the lookup of resources by {@link ClusterClassLoader}.
 *
 * @author Guus der Kinderen
 */
public class ClusterClassLoaderTest
{
    private static final String RESOURCE_NAME = "META-INF/services/org.example.Service";

    private static StubPluginClassLoader hazelcastPluginClassLoader;

    /**
     * Installs a mock server whose plugin manager knows only the Hazelcast plugin.
     */
    @BeforeClass
    public static void setUpServer() throws Exception
    {
        final Path home = Files.createTempDirectory("openfire-hazelcast-test");
        Files.createDirectories(home.resolve("conf"));
        Files.writeString(home.resolve("conf").resolve("openfire.xml"), "<jive><locale>en</locale></jive>");
        JiveGlobals.setHomePath(home);
        final XMPPServer server = mock(XMPPServer.class);
        final PluginManager pluginManager = mock(PluginManager.class);
        final Plugin hazelcastPlugin = mock(Plugin.class);
        hazelcastPluginClassLoader = new StubPluginClassLoader();
        when(server.getPluginManager()).thenReturn(pluginManager);
        when(pluginManager.getPluginByName(HazelcastPlugin.PLUGIN_NAME)).thenReturn(Optional.of(hazelcastPlugin));
        when(pluginManager.getPluginClassloader(hazelcastPlugin)).thenReturn(hazelcastPluginClassLoader);
        when(pluginManager.getMetadataExtractedPlugins()).thenReturn(Collections.emptyMap());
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
     * Verifies that resources found by the Hazelcast plugin's class loader are returned.
     */
    @Test
    public void testResourcesAreFound() throws Exception
    {
        // Setup test fixture.
        final URL resource = new URL("file:/plugins/hazelcast/lib/example.jar!/" + RESOURCE_NAME);
        hazelcastPluginClassLoader.resources = List.of(resource);
        final ClusterClassLoader classLoader = new ClusterClassLoader();

        // Execute system under test.
        final Enumeration<URL> result = classLoader.getResources(RESOURCE_NAME);

        // Verify result.
        Assert.assertEquals("The resource found by the Hazelcast plugin's class loader should be returned.", List.of(resource), Collections.list(result));
    }

    /**
     * Verifies that no resources are returned when no class loader finds any.
     */
    @Test
    public void testNoResourcesFound() throws Exception
    {
        // Setup test fixture.
        hazelcastPluginClassLoader.resources = List.of();
        final ClusterClassLoader classLoader = new ClusterClassLoader();

        // Execute system under test.
        final Enumeration<URL> result = classLoader.getResources(RESOURCE_NAME);

        // Verify result.
        Assert.assertFalse("No resources should be returned when no class loader finds any.", result.hasMoreElements());
    }

    /**
     * A plugin class loader that finds a fixed set of resources for {@link #RESOURCE_NAME}.
     */
    private static class StubPluginClassLoader extends PluginClassLoader
    {
        /**
         * The resources that this class loader finds.
         */
        volatile List<URL> resources = List.of();

        @Override
        public Enumeration<URL> getResources(final String name)
        {
            return RESOURCE_NAME.equals(name) ? Collections.enumeration(resources) : Collections.emptyEnumeration();
        }
    }
}

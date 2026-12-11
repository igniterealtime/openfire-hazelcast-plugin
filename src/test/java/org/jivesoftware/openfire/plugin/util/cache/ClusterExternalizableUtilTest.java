/*
 * Copyright (C) 2022-2026 Ignite Realtime Foundation. All rights reserved.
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

import com.google.common.primitives.Bytes;
import org.dom4j.tree.DefaultElement;
import org.jivesoftware.util.cache.CacheFactory;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.xmpp.packet.JID;
import org.xmpp.packet.Message;

import java.io.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

public class ClusterExternalizableUtilTest
{
    @BeforeClass
    public static void setup() throws Exception {
        CacheFactory.initialize();
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() successfully deserializes a Collection of Messages.
     */
    @Test
    public void testReadObjectWithCollection() throws Exception
    {
        // Setup test fixture.
        final Message m1 = new Message();
        m1.setBody("test one two three");
        m1.setTo(new JID("foo", "example.org", "test"));
        m1.setFrom(new JID("bar", "example.org", "barfoo"));
        final Message m2 = new Message();
        m2.setBody("The brown fox jumped over the ... something");
        m2.setTo(new JID("john", "example.com", "aw23r2"));
        m2.setFrom(new JID("jane", "example.net", "Ψ+"));

        final List<DefaultElement> elements = new LinkedList<>();
        elements.add((DefaultElement) m1.getElement());
        elements.add((DefaultElement) m2.getElement());

        final byte[] buf = javaSerialize(elements);
        final byte[] data = Bytes.concat(new byte[]{10}, intToByteArray(buf.length), buf);

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertTrue("Expected a serialized LinkedList to be deserialized as a LinkedList, but got: " + result, result instanceof LinkedList);
        Assert.assertEquals("Expected the deserialized collection to hold as many elements as the serialized one.", elements.size(), ((Collection<?>) result).size());
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() successfully deserializes multiple instances.
     * Collectively, the instances make up for a Collection of Messages equal to that used in {@link #testReadObjectWithCollection()}
     */
    @Test
    public void testReadObjectWithMultipleInstances() throws Exception
    {
        // Setup test fixture.
        final Message m1 = new Message();
        m1.setBody("test one two three");
        m1.setTo(new JID("foo", "example.org", "test"));
        m1.setFrom(new JID("bar", "example.org", "barfoo"));
        final Message m2 = new Message();
        m2.setBody("The brown fox jumped over the ... something");
        m2.setTo(new JID("john", "example.com", "aw23r2"));
        m2.setFrom(new JID("jane", "example.net", "Ψ+"));

        final List<DefaultElement> elements = new LinkedList<>();
        elements.add((DefaultElement) m1.getElement());
        elements.add((DefaultElement) m2.getElement());

        final byte[] buf1 = javaSerialize(elements.get(0));
        final byte[] buf2 = javaSerialize(elements.get(1));
        final byte[] data = Bytes.concat(new byte[]{2}, intToByteArray(elements.size()), new byte[] {10}, intToByteArray(buf1.length), buf1, new byte[] {10}, intToByteArray(buf2.length), buf2);

        // Execute system under test.
        final Object count;
        final Object first;
        final Object second;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            count = ClusterExternalizableUtil.readObject(in);
            first = ClusterExternalizableUtil.readObject(in);
            second = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertEquals("Expected the first object read from the stream to be the element count.", elements.size(), count);
        Assert.assertTrue("Expected the second object read from the stream to be an element, but got: " + first, first instanceof DefaultElement);
        Assert.assertEquals("Expected the second object read from the stream to equal the first serialized element.", elements.get(0).asXML(), ((DefaultElement) first).asXML());
        Assert.assertTrue("Expected the third object read from the stream to be an element, but got: " + second, second instanceof DefaultElement);
        Assert.assertEquals("Expected the third object read from the stream to equal the second serialized element.", elements.get(1).asXML(), ((DefaultElement) second).asXML());
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() returns null when the type tag indicates a null value (tag 0).
     */
    @Test
    public void testReadObjectNull() throws Exception
    {
        // Setup test fixture.
        final byte[] data = new byte[]{0};

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertNull("Expected type tag 0 to be read as null.", result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() correctly deserializes a Long value (tag 1).
     */
    @Test
    public void testReadObjectLong() throws Exception
    {
        // Setup test fixture.
        final long value = Long.MIN_VALUE;
        final byte[] data;
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeByte(1);
            dos.writeLong(value);
            dos.flush();
            data = bos.toByteArray();
        }

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertEquals("Expected type tag 1 to be read as the Long that was written.", value, result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() correctly deserializes a String value (tag 3).
     */
    @Test
    public void testReadObjectString() throws Exception
    {
        // Setup test fixture.
        final String value = "Test String With Unicode: \uD834\uDD1E";
        final byte[] data;
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeByte(3);
            dos.writeUTF(value);
            dos.flush();
            data = bos.toByteArray();
        }

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertEquals("Expected type tag 3 to be read as the String that was written, including characters outside the BMP.", value, result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() correctly deserializes a Double value (tag 4).
     */
    @Test
    public void testReadObjectDouble() throws Exception
    {
        // Setup test fixture.
        final double value = Double.MAX_VALUE;
        final byte[] data;
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeByte(4);
            dos.writeDouble(value);
            dos.flush();
            data = bos.toByteArray();
        }

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertEquals("Expected type tag 4 to be read as the Double that was written.", value, result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() correctly deserializes a Float value (tag 5).
     */
    @Test
    public void testReadObjectFloat() throws Exception
    {
        // Setup test fixture.
        final float value = Float.MAX_VALUE;
        final byte[] data;
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeByte(5);
            dos.writeFloat(value);
            dos.flush();
            data = bos.toByteArray();
        }

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertEquals("Expected type tag 5 to be read as the Float that was written.", value, result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() correctly deserializes a Boolean value (tag 6).
     */
    @Test
    public void testReadObjectBoolean() throws Exception
    {
        // Setup test fixture.
        final byte[] data;
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeByte(6);
            dos.writeBoolean(true);
            dos.flush();
            data = bos.toByteArray();
        }

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertEquals("Expected type tag 6 to be read as the Boolean that was written.", Boolean.TRUE, result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() correctly deserializes a Date value (tag 8).
     */
    @Test
    public void testReadObjectDate() throws Exception
    {
        // Setup test fixture.
        final Date value = new Date(1_000_000_000_000L);
        final byte[] data;
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeByte(8);
            dos.writeLong(value.getTime());
            dos.flush();
            data = bos.toByteArray();
        }

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertEquals("Expected type tag 8 to be read as the Date that was written.", value, result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() correctly deserializes a byte array (tag 9).
     */
    @Test
    public void testReadObjectByteArray() throws Exception
    {
        // Setup test fixture.
        final byte[] value = new byte[]{(byte) 0xDE, (byte) 0xAD, (byte) 0xBE, (byte) 0xEF};
        final byte[] data;
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeByte(9);
            dos.writeInt(value.length);
            dos.write(value);
            dos.flush();
            data = bos.toByteArray();
        }

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertTrue("Expected type tag 9 to be read as a byte array, but got: " + result, result instanceof byte[]);
        Assert.assertArrayEquals("Expected type tag 9 to be read as the bytes that were written.", value, (byte[]) result);
    }

    /**
     * Verifies that ClusterExternalizableUtil.readObject() throws an IOException for an unrecognised type tag.
     */
    @Test
    public void testReadObjectUnknownTypeTag() throws Exception
    {
        // Setup test fixture.
        // Type tag 7 is not assigned. The trailing bytes make sure that a tag that is wrongly read as a value does not
        // run out of input, which would also raise an IOException.
        final byte[] data = new byte[]{7, 0, 0, 0, 0, 0, 0, 0, 0};

        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            // Execute system under test.
            final ThrowingRunnable read = () -> ClusterExternalizableUtil.readObject(in);

            // Verify result.
            Assert.assertThrows("Expected an unassigned type tag to be refused with an IOException.", IOException.class, read);
        }
    }

    /**
     * Verifies that a Map with non-String Serializable keys survives a write/read round-trip through
     * writeSerializableMap/readSerializableMap.
     */
    @Test
    public void testWriteReadSerializableMapNonStringKeys() throws Exception
    {
        // Setup test fixture.
        final Map<Integer, UUID> input = new HashMap<>();
        input.put(1, UUID.fromString("00000000-0000-0000-0000-000000000001"));
        input.put(2, UUID.fromString("00000000-0000-0000-0000-000000000002"));

        final Bus bus = new Bus();
        new ClusterExternalizableUtil().writeSerializableMap(bus.getDataOutput(), input);

        // Execute system under test.
        final Map<Integer, UUID> result = new HashMap<>();
        final int reportedCount = new ClusterExternalizableUtil().readSerializableMap(
            bus.getDataInput(), result, getClass().getClassLoader());

        // Verify result.
        Assert.assertEquals("Expected readSerializableMap to report the number of entries that were written.", input.size(), reportedCount);
        Assert.assertEquals("Expected the map that was read to equal the map that was written, including its Integer keys.", input, result);
    }

    /**
     * Verifies that deserializing an object for the first time registers its class in the cache.
     */
    @Test
    public void testFirstDeserializationPopulatesClassCache() throws Exception
    {
        // Setup test fixture.
        ClusterExternalizableUtil.purgeCachedClassDefinitions();
        final byte[] buf = javaSerialize(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        final byte[] data = Bytes.concat(new byte[]{10}, intToByteArray(buf.length), buf);

        // Execute system under test.
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertTrue("Expected the UUID class to be cached after its first deserialization.", ClusterExternalizableUtil.isClassCached(UUID.class.getName()));
    }

    /**
     * Verifies that after calling purgeCachedClassDefinitions, deserialization still succeeds (the cache
     * miss is handled gracefully by reloading the class).
     */
    @Test
    public void testPurgeCachedClassDefinitionsAllowsSubsequentDeserialization() throws Exception
    {
        // Setup test fixture.
        final UUID value = UUID.fromString("00000000-0000-0000-0000-000000000001");
        final byte[] buf = javaSerialize(value);
        final byte[] data = Bytes.concat(new byte[]{10}, intToByteArray(buf.length), buf);

        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            ClusterExternalizableUtil.readObject(in);
        }
        ClusterExternalizableUtil.purgeCachedClassDefinitions();
        final boolean cachedAfterPurge = ClusterExternalizableUtil.isClassCached(UUID.class.getName());

        // Execute system under test.
        final Object result;
        try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            result = ClusterExternalizableUtil.readObject(in);
        }

        // Verify result.
        Assert.assertFalse("Expected the UUID class to be removed from the cache by the purge.", cachedAfterPurge);
        Assert.assertEquals("Expected an object to be deserialized after the class cache was purged.", value, result);
    }

    /**
     * Serializes an object with standard Java serialization.
     *
     * @param object the object to serialize.
     * @return the serialized form.
     */
    private static byte[] javaSerialize(final Object object) throws IOException {
        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (final ObjectOutputStream oos = new ObjectOutputStream(bos)) {
            oos.writeObject(object);
        }
        return bos.toByteArray();
    }

    /**
     * Encodes an int as the four bytes that DataOutput.writeInt produces.
     *
     * @param i the value to encode.
     * @return the encoded value.
     */
    private byte[] intToByteArray(final int i) throws IOException {
        try (final ByteArrayOutputStream bos = new ByteArrayOutputStream();
             final DataOutputStream dos = new DataOutputStream(bos)) {
            dos.writeInt(i);
            dos.flush();
            return bos.toByteArray();
        }
    }

    /**
     * Verifies that an object can be read on a thread whose context class loader cannot find the classes of Openfire
     * (as is the case for threads of ForkJoinPool.commonPool), when those classes have not been cached. See issue #157.
     */
    @Test(timeout = 10_000)
    public void testReadObjectOnThreadWithContextClassLoaderThatCannotFindOpenfireClasses() throws Exception
    {
        // Setup test fixture.
        final Message message = new Message();
        message.setBody("test");
        final byte[] buf = javaSerialize(message.getElement());
        final byte[] data = Bytes.concat(new byte[]{10}, intToByteArray(buf.length), buf);
        ClusterExternalizableUtil.purgeCachedClassDefinitions();
        final ClassLoader bootstrapOnly = new URLClassLoader(new URL[0], null);
        final AtomicReference<Object> result = new AtomicReference<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread thread = new Thread(() -> {
            try (final DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
                result.set(ClusterExternalizableUtil.readObject(in));
            } catch (final Throwable t) {
                failure.set(t);
            }
        });
        thread.setContextClassLoader(bootstrapOnly);

        // Execute system under test.
        thread.start();
        thread.join();

        // Verify result.
        Assert.assertNull("Expected the element to be read although the context class loader of the thread cannot find its class, but reading failed with: " + failure.get(), failure.get());
        Assert.assertTrue("Expected a serialized element to be deserialized as a DefaultElement, but got: " + result.get(), result.get() instanceof DefaultElement);
    }

    /**
     * Verifies that a class that neither the context class loader of the thread nor the class loader of the plugin can
     * find (such as a class of another plugin) is looked up with the cluster class loader. See issue #157.
     */
    @Test(timeout = 10_000)
    public void testLoadClassFallsBackToClusterClassLoader() throws Exception
    {
        // Setup test fixture.
        final String className = "org.example.OnlyInAnotherPlugin";
        final Class<?> expected = StandInClass.class;
        final ClassLoader otherPlugins = new ClassLoader(null) {
            @Override
            protected Class<?> findClass(final String name) throws ClassNotFoundException {
                if (name.equals(className)) {
                    return expected;
                }
                throw new ClassNotFoundException(name);
            }
        };
        ClusterExternalizableUtil.purgeCachedClassDefinitions();
        ClusterExternalizableUtil.setClusterClassLoader(otherPlugins);
        try {
            // Execute system under test.
            final Object result = loadClassOnThreadWithBootstrapOnlyContextClassLoader(className);

            // Verify result.
            Assert.assertSame("Expected the class that only the cluster class loader can find to be found through it, but got: " + result, expected, result);
        } finally {
            ClusterExternalizableUtil.setClusterClassLoader(null);
            ClusterExternalizableUtil.purgeCachedClassDefinitions();
        }
    }

    /**
     * Verifies that a class that the class loader of the plugin can find is not looked up with the cluster class loader,
     * which takes the lock of Openfire's PluginManager for every lookup. See issue #157.
     */
    @Test(timeout = 10_000)
    public void testLoadClassPrefersPluginClassLoaderOverClusterClassLoader() throws Exception
    {
        // Setup test fixture.
        final String className = DefaultElement.class.getName();
        final ClassLoader clusterStandIn = new ClassLoader(null) {
            @Override
            protected Class<?> findClass(final String name) {
                return StandInClass.class;
            }
        };
        ClusterExternalizableUtil.purgeCachedClassDefinitions();
        ClusterExternalizableUtil.setClusterClassLoader(clusterStandIn);
        try {
            // Execute system under test.
            final Object result = loadClassOnThreadWithBootstrapOnlyContextClassLoader(className);

            // Verify result.
            Assert.assertSame("Expected a class that the class loader of the plugin can find to be found through it, rather than through the cluster class loader, but got: " + result, DefaultElement.class, result);
        } finally {
            ClusterExternalizableUtil.setClusterClassLoader(null);
            ClusterExternalizableUtil.purgeCachedClassDefinitions();
        }
    }

    /**
     * Verifies that a class that no class loader can find is reported as not found, with the failure of the context class
     * loader of the thread kept as a suppressed exception. See issue #157.
     */
    @Test(timeout = 10_000)
    public void testLoadClassNotFoundByAnyClassLoader() throws Exception
    {
        // Setup test fixture.
        final String className = "org.example.DoesNotExist";
        ClusterExternalizableUtil.purgeCachedClassDefinitions();

        // Execute system under test.
        final Object result = loadClassOnThreadWithBootstrapOnlyContextClassLoader(className);

        // Verify result.
        Assert.assertTrue("Expected a class that no class loader can find to fail with a ClassNotFoundException, but got: " + result, result instanceof ClassNotFoundException);
        Assert.assertEquals("Expected the failure of the context class loader to be kept as a suppressed exception, but got: " + Arrays.toString(((ClassNotFoundException) result).getSuppressed()), 1, ((ClassNotFoundException) result).getSuppressed().length);
    }

    /**
     * Loads a class with {@link ClusterExternalizableUtil#loadClass(String)} on a new thread whose context class loader
     * finds only the classes of the JDK.
     *
     * @param className the name of the class to load.
     * @return the class that was loaded, or what was thrown while loading it.
     */
    private static Object loadClassOnThreadWithBootstrapOnlyContextClassLoader(final String className) throws InterruptedException
    {
        final AtomicReference<Object> result = new AtomicReference<>();
        final Thread thread = new Thread(() -> {
            try {
                result.set(ClusterExternalizableUtil.loadClass(className));
            } catch (final Throwable t) {
                result.set(t);
            }
        });
        thread.setContextClassLoader(new URLClassLoader(new URL[0], null));
        thread.start();
        thread.join();
        return result.get();
    }

    /**
     * A class that a stand-in class loader returns in tests.
     */
    private static class StandInClass {}

    /**
     * Utility class that generates a DataOutput and DataInput that share a common resource, meaning that what is
     * written to the DataOutput becomes available for reading on the DataInput.
     *
     * Instances are single-use. DataOutput should be written to before DataInput is obtained.
     */
    public static class Bus
    {
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();

        /**
         * Returns a DataOutput that writes to the shared buffer.
         *
         * @return a DataOutput backed by this bus.
         */
        public DataOutput getDataOutput() {
            return new DataOutputStream(baos);
        }

        /**
         * Returns a DataInput that reads what was written to the shared buffer so far.
         *
         * @return a DataInput backed by a copy of this bus's content.
         */
        public DataInput getDataInput() {
            return new DataInputStream(new ByteArrayInputStream(baos.toByteArray()));
        }
    }
}

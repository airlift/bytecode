/*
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
/***
 * ASM tests
 * Copyright (c) 2002-2005 France Telecom
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 * 1. Redistributions of source code must retain the above copyright
 *    notice, this list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright
 *    notice, this list of conditions and the following disclaimer in the
 *    documentation and/or other materials provided with the distribution.
 * 3. Neither the name of the copyright holders nor the names of its
 *    contributors may be used to endorse or promote products derived from
 *    this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF
 * THE POSSIBILITY OF SUCH DAMAGE.
 */
package io.airlift.bytecode;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import jakarta.annotation.Nullable;
import org.objectweb.asm.ClassReader;

import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles.Lookup;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static io.airlift.bytecode.ParameterizedType.typeFromPathName;
import static java.util.Objects.requireNonNull;

public class ClassInfoLoader
{
    // Only caches bootstrap java/ classes (loaded with null ClassLoader), which never unload
    private static final ConcurrentMap<String, Class<?>> JAVA_CLASS_CACHE = new ConcurrentHashMap<>();

    @Nullable
    static Class<?> tryGetBootstrapJavaClass(String internalName)
    {
        if (!internalName.startsWith("java/")) {
            return null;
        }
        Class<?> cached = JAVA_CLASS_CACHE.get(internalName);
        if (cached != null) {
            return cached;
        }
        try {
            Class<?> loaded = Class.forName(internalName.replace('/', '.'), false, null);
            JAVA_CLASS_CACHE.putIfAbsent(internalName, loaded);
            return loaded;
        }
        catch (ClassNotFoundException ignored) {
            return null;
        }
    }

    public static ClassInfoLoader createClassInfoLoader(ClassDefinition classDefinition, Lookup lookup)
    {
        requireNonNull(classDefinition, "classDefinition is null");
        return new ClassInfoLoader(
                ImmutableMap.of(classDefinition.getType().getClassName(), classDefinition),
                new LookupLoader(lookup));
    }

    static ClassInfoLoader createClassInfoLoader(ClassDefinition classDefinition, ClassLoader classLoader)
    {
        requireNonNull(classDefinition, "classDefinition is null");
        return new ClassInfoLoader(
                ImmutableMap.of(classDefinition.getType().getClassName(), classDefinition),
                new ClassLoaderLoader(classLoader));
    }

    public static ClassInfoLoader createClassInfoLoader(Iterable<ClassDefinition> classDefinitions, ClassLoader classLoader)
    {
        ImmutableMap.Builder<String, ClassDefinition> definitions = ImmutableMap.builder();
        for (ClassDefinition classDefinition : classDefinitions) {
            definitions.put(classDefinition.getType().getClassName(), classDefinition);
        }
        return new ClassInfoLoader(definitions.buildOrThrow(), new ClassLoaderLoader(classLoader));
    }

    private final Map<String, ClassDefinition> classDefinitions;
    private final Loader loader;
    private final Map<String, ClassInfo> classInfoCache = new HashMap<>();

    private ClassInfoLoader(Map<String, ClassDefinition> classDefinitions, Loader loader)
    {
        this.classDefinitions = classDefinitions;
        this.loader = loader;
    }

    public ClassInfo loadClassInfo(ParameterizedType type)
    {
        requireNonNull(type, "type is null");
        return loadClassInfo(type.getClassName(), type);
    }

    ClassInfo loadClassInfo(String internalName)
    {
        return loadClassInfo(internalName, null);
    }

    private ClassInfo loadClassInfo(String internalName, @Nullable ParameterizedType type)
    {
        ClassInfo classInfo = classInfoCache.get(internalName);
        if (classInfo == null) {
            classInfo = readClassInfoQuick(internalName, type);
            classInfoCache.put(internalName, classInfo);
        }
        return classInfo;
    }

    private ClassInfo readClassInfoQuick(String internalName, @Nullable ParameterizedType type)
    {
        // check for user supplied class definition
        ClassDefinition classDefinition = classDefinitions.get(internalName);
        if (classDefinition != null) {
            return new ClassInfo(this, classDefinition);
        }

        // check the static bootstrap java/ cache first (bootstrap classes never unload),
        // then resolve through the loader: already loaded classes are a cheap lookup,
        // while reading the class file parses the whole constant pool
        Class<?> loadedClass = tryGetBootstrapJavaClass(internalName);
        if (loadedClass == null) {
            loadedClass = loader.tryLoadClass(internalName);
        }
        if (loadedClass != null) {
            return new ClassInfo(this, loadedClass);
        }

        // fall back to reading the class file
        ClassReader classReader = loader.createByteCodeClassReader(internalName);
        if (classReader == null) {
            // load class directly to throw a descriptive exception
            return new ClassInfo(this, loader.loadClass(internalName));
        }

        // only the header is needed: computing common superclasses for frames
        // uses just the access flags, superclass, and interfaces
        int header = classReader.header;
        int access = classReader.readUnsignedShort(header);

        char[] buf = new char[classReader.getMaxStringLength()];

        // read super class name
        String superClassName = classReader.readClass(header + 4, buf);
        ParameterizedType superClass = superClassName == null ? null : typeFromPathName(superClassName);

        // read each interface name
        int interfaceCount = classReader.readUnsignedShort(header + 6);
        ImmutableList.Builder<ParameterizedType> interfaces = ImmutableList.builderWithExpectedSize(interfaceCount);
        header += 8;
        for (int i = 0; i < interfaceCount; ++i) {
            interfaces.add(typeFromPathName(classReader.readClass(header, buf)));
            header += 2;
        }
        ParameterizedType resolvedType = type != null ? type : typeFromPathName(internalName);
        return new ClassInfo(this, resolvedType, access, superClass, interfaces.build());
    }

    private interface Loader
    {
        @Nullable
        Class<?> tryLoadClass(String internalName);

        @Nullable
        ClassReader createByteCodeClassReader(String internalName);

        Class<?> loadClass(String internalName);
    }

    private static class LookupLoader
            implements Loader
    {
        private final Lookup lookup;

        public LookupLoader(Lookup lookup)
        {
            this.lookup = requireNonNull(lookup, "lookup is null");
        }

        @Override
        @Nullable
        public Class<?> tryLoadClass(String internalName)
        {
            try {
                return lookup.findClass(internalName.replace('/', '.'));
            }
            catch (ClassNotFoundException | IllegalAccessException ignored) {
                return null;
            }
        }

        @Override
        @Nullable
        public ClassReader createByteCodeClassReader(String internalName)
        {
            return null;
        }

        @Override
        public Class<?> loadClass(String internalName)
        {
            try {
                return lookup.findClass(internalName.replace('/', '.'));
            }
            catch (ClassNotFoundException | IllegalAccessException e) {
                throw new RuntimeException("Class not found " + internalName, e);
            }
        }
    }

    private static class ClassLoaderLoader
            implements Loader
    {
        private final ClassLoader classLoader;

        public ClassLoaderLoader(ClassLoader classLoader)
        {
            this.classLoader = requireNonNull(classLoader, "classLoader is null");
        }

        @Override
        @Nullable
        public Class<?> tryLoadClass(String internalName)
        {
            try {
                // load without initializing: already loaded classes resolve
                // without any class file access
                return Class.forName(internalName.replace('/', '.'), false, classLoader);
            }
            catch (ClassNotFoundException | LinkageError ignored) {
                return null;
            }
        }

        @Override
        @Nullable
        public ClassReader createByteCodeClassReader(String internalName)
        {
            String classFileName = internalName + ".class";
            try (InputStream inputStream = classLoader.getResourceAsStream(classFileName)) {
                if (inputStream == null) {
                    return null;
                }
                return new ClassReader(inputStream);
            }
            catch (IOException ignored) {
                return null;
            }
        }

        @Override
        public Class<?> loadClass(String internalName)
        {
            try {
                return classLoader.loadClass(internalName.replace('/', '.'));
            }
            catch (ClassNotFoundException e) {
                throw new RuntimeException("Class not found " + internalName, e);
            }
        }
    }
}

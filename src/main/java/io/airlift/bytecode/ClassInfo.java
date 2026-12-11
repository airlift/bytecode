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
import jakarta.annotation.Nullable;
import org.objectweb.asm.Opcodes;

import java.util.List;

import static io.airlift.bytecode.ParameterizedType.type;
import static java.util.Objects.requireNonNull;

/**
 * @author Eugene Kuleshov
 */
public class ClassInfo
{
    private static final ParameterizedType OBJECT_TYPE = type(Object.class);

    private final ClassInfoLoader loader;
    private final ParameterizedType type;
    private final int access;
    @Nullable
    private final Class<?> loadedClass;
    @Nullable
    private final ParameterizedType superClass;
    @Nullable
    private final List<ParameterizedType> interfaces;
    @Nullable
    private ClassInfo cachedSuperclass;
    private boolean cachedSuperclassInitialized;
    @Nullable
    private List<ClassInfo> cachedInterfaces;

    ClassInfo(ClassInfoLoader loader, ClassDefinition classDefinition)
    {
        this.loader = requireNonNull(loader, "loader is null");
        requireNonNull(classDefinition, "classDefinition is null");
        this.loadedClass = null;
        this.type = classDefinition.getType();
        this.access = classDefinition.getClassAccessFlags();
        this.superClass = classDefinition.getSuperClass();
        this.interfaces = classDefinition.getInterfaces();
    }

    ClassInfo(ClassInfoLoader loader, Class<?> aClass)
    {
        this.loader = requireNonNull(loader, "loader is null");
        requireNonNull(aClass, "aClass is null");
        this.loadedClass = aClass;
        this.type = type(aClass);
        this.access = aClass.getModifiers();
        this.superClass = null;
        this.interfaces = null;
    }

    ClassInfo(ClassInfoLoader loader, ParameterizedType type, int access, ParameterizedType superClass, Iterable<ParameterizedType> interfaces)
    {
        requireNonNull(loader, "loader is null");
        requireNonNull(type, "type is null");
        requireNonNull(interfaces, "interfaces is null");

        this.loader = loader;
        this.loadedClass = null;
        this.type = type;
        this.access = access;
        this.superClass = superClass;
        this.interfaces = ImmutableList.copyOf(interfaces);
    }

    @Nullable
    Class<?> getLoadedClass()
    {
        return loadedClass;
    }

    public ParameterizedType getType()
    {
        return type;
    }

    public int getModifiers()
    {
        return access;
    }

    public ClassInfo getSuperclass()
    {
        if (!cachedSuperclassInitialized) {
            ParameterizedType superType;
            if (loadedClass != null) {
                Class<?> superClazz = loadedClass.getSuperclass();
                superType = superClazz == null ? null : type(superClazz);
            }
            else {
                superType = superClass;
            }
            cachedSuperclass = superType == null ? null : loader.loadClassInfo(superType);
            cachedSuperclassInitialized = true;
        }
        return cachedSuperclass;
    }

    public List<ClassInfo> getInterfaces()
    {
        if (cachedInterfaces == null) {
            if (loadedClass != null) {
                Class<?>[] rawInterfaces = loadedClass.getInterfaces();
                ImmutableList.Builder<ClassInfo> builder = ImmutableList.builderWithExpectedSize(rawInterfaces.length);
                for (Class<?> rawInterface : rawInterfaces) {
                    builder.add(loader.loadClassInfo(type(rawInterface)));
                }
                cachedInterfaces = builder.build();
            }
            else {
                ImmutableList.Builder<ClassInfo> builder = ImmutableList.builderWithExpectedSize(interfaces.size());
                for (ParameterizedType interfaceType : interfaces) {
                    builder.add(loader.loadClassInfo(interfaceType));
                }
                cachedInterfaces = builder.build();
            }
        }
        return cachedInterfaces;
    }

    boolean isInterface()
    {
        return (access & Opcodes.ACC_INTERFACE) != 0;
    }

    private boolean implementsInterface(ClassInfo that)
    {
        for (ClassInfo classInfo = this; classInfo != null; classInfo = classInfo.getSuperclass()) {
            List<ClassInfo> classInterfaces = classInfo.getInterfaces();
            for (int i = 0; i < classInterfaces.size(); i++) {
                ClassInfo anInterface = classInterfaces.get(i);
                if (anInterface.type.equals(that.type) || anInterface.implementsInterface(that)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isSubclassOf(ClassInfo that)
    {
        for (ClassInfo classInfo = getSuperclass(); classInfo != null; classInfo = classInfo.getSuperclass()) {
            if (classInfo.type.equals(that.type)) {
                return true;
            }
        }
        return false;
    }

    public boolean isAssignableFrom(ClassInfo that)
    {
        if (this == that) {
            return true;
        }

        if (this.loadedClass != null && that.loadedClass != null) {
            return this.loadedClass.isAssignableFrom(that.loadedClass);
        }

        if (this.type.equals(that.type) || this.type.equals(OBJECT_TYPE)) {
            return true;
        }

        if (isInterface()) {
            return that.implementsInterface(this);
        }

        return that.isSubclassOf(this);
    }

    @Override
    public String toString()
    {
        return type.toString();
    }
}

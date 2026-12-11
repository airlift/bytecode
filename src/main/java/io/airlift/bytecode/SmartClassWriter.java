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
package io.airlift.bytecode;

import org.objectweb.asm.ClassWriter;

import static io.airlift.bytecode.ParameterizedType.type;

public class SmartClassWriter
        extends ClassWriter
{
    private static final String OBJECT_CLASS_NAME = "java/lang/Object";

    private final ClassInfoLoader classInfoLoader;

    public SmartClassWriter(ClassInfoLoader classInfoLoader)
    {
        super(ClassWriter.COMPUTE_FRAMES);
        this.classInfoLoader = classInfoLoader;
    }

    @Override
    protected String getCommonSuperClass(String aType, String bType)
    {
        if (aType.equals(bType)) {
            return aType;
        }
        if (aType.equals(OBJECT_CLASS_NAME) || bType.equals(OBJECT_CLASS_NAME)) {
            return OBJECT_CLASS_NAME;
        }

        Class<?> aClass = ClassInfoLoader.tryGetBootstrapJavaClass(aType);
        Class<?> bClass = ClassInfoLoader.tryGetBootstrapJavaClass(bType);
        if (aClass != null && bClass != null) {
            return commonSuperClass(aType, aClass, bType, bClass);
        }

        ClassInfo aClassInfo = classInfoLoader.loadClassInfo(aType);
        ClassInfo bClassInfo = classInfoLoader.loadClassInfo(bType);

        aClass = aClassInfo.getLoadedClass();
        bClass = bClassInfo.getLoadedClass();
        if (aClass != null && bClass != null) {
            return commonSuperClass(aType, aClass, bType, bClass);
        }

        if (aClassInfo.isAssignableFrom(bClassInfo)) {
            return aType;
        }
        if (bClassInfo.isAssignableFrom(aClassInfo)) {
            return bType;
        }
        if (aClassInfo.isInterface() || bClassInfo.isInterface()) {
            return OBJECT_CLASS_NAME;
        }
        else {
            do {
                aClassInfo = aClassInfo.getSuperclass();
            }
            while (!aClassInfo.isAssignableFrom(bClassInfo));
            return aClassInfo.getType().getClassName();
        }
    }

    private static String commonSuperClass(String aType, Class<?> aClass, String bType, Class<?> bClass)
    {
        if (aClass.isAssignableFrom(bClass)) {
            return aType;
        }
        if (bClass.isAssignableFrom(aClass)) {
            return bType;
        }
        if (aClass.isInterface() || bClass.isInterface()) {
            return OBJECT_CLASS_NAME;
        }
        do {
            aClass = aClass.getSuperclass();
        }
        while (!aClass.isAssignableFrom(bClass));
        return type(aClass).getClassName();
    }
}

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

import java.io.Writer;
import java.lang.invoke.MethodHandles.Lookup;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static io.airlift.bytecode.ClassInfoLoader.createClassInfoLoader;
import static java.util.Objects.requireNonNull;

public class HiddenClassGenerator
{
    private final Lookup lookup;
    private final ByteCodeGenerator byteCodeGenerator;

    public static HiddenClassGenerator hiddenClassGenerator(Lookup lookup)
    {
        return new HiddenClassGenerator(lookup, ByteCodeGenerator.byteCodeGenerator());
    }

    private HiddenClassGenerator(Lookup lookup, ByteCodeGenerator byteCodeGenerator)
    {
        this.lookup = lookup;
        this.byteCodeGenerator = byteCodeGenerator;
    }

    public HiddenClassGenerator fakeLineNumbers(boolean fakeLineNumbers)
    {
        return new HiddenClassGenerator(lookup, byteCodeGenerator.fakeLineNumbers(fakeLineNumbers));
    }

    /**
     * Omit debug info (SourceFile, LineNumberTable, LocalVariableTable) from generated classes.
     * Takes precedence over {@link #fakeLineNumbers}.
     */
    public HiddenClassGenerator omitDebugInfo(boolean omitDebugInfo)
    {
        return new HiddenClassGenerator(lookup, byteCodeGenerator.omitDebugInfo(omitDebugInfo));
    }

    public HiddenClassGenerator runAsmVerifier(boolean runAsmVerifier)
    {
        return new HiddenClassGenerator(lookup, byteCodeGenerator.runAsmVerifier(runAsmVerifier ? new LookupClassLoader(lookup) : null));
    }

    public HiddenClassGenerator dumpRawBytecode(boolean dumpRawBytecode)
    {
        return new HiddenClassGenerator(lookup, byteCodeGenerator.dumpRawBytecode(dumpRawBytecode));
    }

    public HiddenClassGenerator outputTo(Writer output)
    {
        return new HiddenClassGenerator(lookup, byteCodeGenerator.outputTo(output));
    }

    public HiddenClassGenerator dumpClassFilesTo(Path dumpClassPath)
    {
        return dumpClassFilesTo(Optional.of(dumpClassPath));
    }

    public HiddenClassGenerator dumpClassFilesTo(Optional<Path> dumpClassPath)
    {
        return new HiddenClassGenerator(lookup, byteCodeGenerator.dumpClassFilesTo(dumpClassPath));
    }

    /**
     * Sets ASM's per-method budgets for the tracked allocations and operations spent computing
     * stack map frames. Both limits must be positive. A method exceeding either budget fails with
     * a {@link CompilationException} caused by {@link org.objectweb.asm.LimitExceededException}.
     * Defaults to 256 MB of tracked allocations and 2.5 billion operations.
     *
     * @see org.objectweb.asm.ClassWriter#setComputeLimits(int, long)
     */
    public HiddenClassGenerator computeLimits(int maxBytes, long maxOperations)
    {
        return new HiddenClassGenerator(lookup, byteCodeGenerator.computeLimits(maxBytes, maxOperations));
    }

    /**
     * Defines the class with the binder's bound objects as its class data. A binder
     * with no bindings defines the class without class data.
     */
    public <T> Class<? extends T> defineHiddenClass(ClassDefinition classDefinition, Class<T> superType, ClassDataBinder binder)
    {
        requireNonNull(binder, "binder is null");
        List<Object> bindings = binder.getBindings();
        return defineHiddenClass(classDefinition, superType, bindings.isEmpty() ? Optional.empty() : Optional.of(bindings));
    }

    public <T> Class<? extends T> defineHiddenClass(ClassDefinition classDefinition, Class<T> superType, Optional<Object> classData)
    {
        return defineHiddenClass(generateBytes(classDefinition), superType, classData);
    }

    /**
     * Generates the class file bytes of a hidden class without defining it. The bytes can
     * be passed to {@link #defineHiddenClass(byte[], Class, Optional)} any number of times,
     * each definition with its own class data.
     */
    public byte[] generateBytes(ClassDefinition classDefinition)
    {
        ClassInfoLoader classInfoLoader = createClassInfoLoader(classDefinition, lookup);
        return byteCodeGenerator.generateByteCode(classInfoLoader, classDefinition);
    }

    public <T> Class<? extends T> defineHiddenClass(byte[] bytecode, Class<T> superType, Optional<Object> classData)
    {
        Lookup definedClassLookup;
        try {
            if (classData.isEmpty()) {
                definedClassLookup = lookup.defineHiddenClass(bytecode, true);
            }
            else {
                definedClassLookup = lookup.defineHiddenClassWithClassData(bytecode, classData.orElseThrow(), true);
            }
        }
        catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
        return definedClassLookup.lookupClass().asSubclass(superType);
    }

    private static class LookupClassLoader
            extends ClassLoader
    {
        private final Lookup lookup;

        public LookupClassLoader(Lookup lookup)
        {
            this.lookup = lookup;
        }

        @Override
        protected Class<?> findClass(String name)
                throws ClassNotFoundException
        {
            try {
                return lookup.findClass(name);
            }
            catch (IllegalAccessException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }
}

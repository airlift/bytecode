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

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.LimitExceededException;
import org.objectweb.asm.util.CheckClassAdapter;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceClassVisitor;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.airlift.bytecode.ParameterizedType.typeFromJavaClassName;
import static java.io.Writer.nullWriter;
import static java.nio.file.Files.createDirectories;
import static java.util.Objects.requireNonNull;

class ByteCodeGenerator
{
    // ASM's defaults (10 MB, 100M operations) are sized for hand-written methods; generated
    // expressions can legitimately exceed them, but pathological methods should still fail
    private static final int DEFAULT_COMPUTE_MAX_BYTES = 256 * 1024 * 1024;
    private static final long DEFAULT_COMPUTE_MAX_OPERATIONS = 2_500_000_000L;

    private final boolean fakeLineNumbers;
    private final boolean omitDebugInfo;
    private final ClassLoader runAsmVerifierClassLoader;
    private final boolean dumpRawBytecode;
    private final Writer output;
    private final Optional<Path> dumpClassPath;
    private final int computeMaxBytes;
    private final long computeMaxOperations;

    public static ByteCodeGenerator byteCodeGenerator()
    {
        return new ByteCodeGenerator(false, false, null, false, nullWriter(), Optional.empty(), DEFAULT_COMPUTE_MAX_BYTES, DEFAULT_COMPUTE_MAX_OPERATIONS);
    }

    private ByteCodeGenerator(
            boolean fakeLineNumbers,
            boolean omitDebugInfo,
            ClassLoader runAsmVerifierClassLoader,
            boolean dumpRawBytecode,
            Writer output,
            Optional<Path> dumpClassPath,
            int computeMaxBytes,
            long computeMaxOperations)
    {
        this.fakeLineNumbers = fakeLineNumbers;
        this.omitDebugInfo = omitDebugInfo;
        this.runAsmVerifierClassLoader = runAsmVerifierClassLoader;
        this.dumpRawBytecode = dumpRawBytecode;
        this.output = requireNonNull(output, "output is null");
        this.dumpClassPath = requireNonNull(dumpClassPath, "dumpClassPath is null");
        this.computeMaxBytes = computeMaxBytes;
        this.computeMaxOperations = computeMaxOperations;
    }

    public ByteCodeGenerator fakeLineNumbers(boolean fakeLineNumbers)
    {
        return new ByteCodeGenerator(fakeLineNumbers, omitDebugInfo, runAsmVerifierClassLoader, dumpRawBytecode, output, dumpClassPath, computeMaxBytes, computeMaxOperations);
    }

    public ByteCodeGenerator omitDebugInfo(boolean omitDebugInfo)
    {
        return new ByteCodeGenerator(fakeLineNumbers, omitDebugInfo, runAsmVerifierClassLoader, dumpRawBytecode, output, dumpClassPath, computeMaxBytes, computeMaxOperations);
    }

    public ByteCodeGenerator runAsmVerifier(ClassLoader runAsmVerifierClassLoader)
    {
        return new ByteCodeGenerator(fakeLineNumbers, omitDebugInfo, runAsmVerifierClassLoader, dumpRawBytecode, output, dumpClassPath, computeMaxBytes, computeMaxOperations);
    }

    public ByteCodeGenerator dumpRawBytecode(boolean dumpRawBytecode)
    {
        return new ByteCodeGenerator(fakeLineNumbers, omitDebugInfo, runAsmVerifierClassLoader, dumpRawBytecode, output, dumpClassPath, computeMaxBytes, computeMaxOperations);
    }

    public ByteCodeGenerator outputTo(Writer output)
    {
        return new ByteCodeGenerator(fakeLineNumbers, omitDebugInfo, runAsmVerifierClassLoader, dumpRawBytecode, output, dumpClassPath, computeMaxBytes, computeMaxOperations);
    }

    public ByteCodeGenerator dumpClassFilesTo(Optional<Path> dumpClassPath)
    {
        return new ByteCodeGenerator(fakeLineNumbers, omitDebugInfo, runAsmVerifierClassLoader, dumpRawBytecode, output, dumpClassPath, computeMaxBytes, computeMaxOperations);
    }

    public ByteCodeGenerator computeLimits(int maxBytes, long maxOperations)
    {
        checkArgument(maxBytes > 0, "maxBytes must be positive");
        checkArgument(maxOperations > 0, "maxOperations must be positive");
        return new ByteCodeGenerator(fakeLineNumbers, omitDebugInfo, runAsmVerifierClassLoader, dumpRawBytecode, output, dumpClassPath, maxBytes, maxOperations);
    }

    public byte[] generateByteCode(ClassInfoLoader classInfoLoader, ClassDefinition classDefinition)
    {
        ClassWriter writer = new SmartClassWriter(classInfoLoader);
        writer.setComputeLimits(computeMaxBytes, computeMaxOperations);

        // omitting debug info takes precedence over fake line numbers, which would be stripped anyway
        ClassVisitor visitor = writer;
        if (omitDebugInfo) {
            visitor = new OmitDebugInfoClassVisitor(visitor);
        }
        else if (fakeLineNumbers) {
            visitor = new AddFakeLineNumberClassVisitor(visitor);
        }

        try {
            classDefinition.visit(visitor);
        }
        catch (LimitExceededException e) {
            throw new CompilationException("Error compiling class: " + classDefinition.getName(), e);
        }
        catch (IndexOutOfBoundsException | NegativeArraySizeException e) {
            StringWriter out = new StringWriter();
            classDefinition.visit(new TraceClassVisitor(null, new Textifier(), new PrintWriter(out)));
            throw new IllegalArgumentException("Error processing class definition:\n" + out, e);
        }

        byte[] bytecode;
        try {
            bytecode = writer.toByteArray();
        }
        catch (RuntimeException e) {
            throw new CompilationException("Error compiling class: " + classDefinition.getName(), e);
        }

        dumpClassPath.ifPresent(path -> {
            String className = classDefinition.getType().getJavaClassName();
            String name = typeFromJavaClassName(className).getClassName() + ".class";
            Path file = path.resolve(name).toAbsolutePath();
            try {
                createDirectories(file.getParent());
                Files.write(file, bytecode);
            }
            catch (IOException e) {
                throw new UncheckedIOException("Failed to write generated class file: " + file, e);
            }
        });

        if (dumpRawBytecode) {
            ClassReader classReader = new ClassReader(bytecode);
            classReader.accept(new TraceClassVisitor(new PrintWriter(output)), ClassReader.EXPAND_FRAMES);
        }

        if (runAsmVerifierClassLoader != null) {
            ClassReader reader = new ClassReader(bytecode);
            CheckClassAdapter.verify(reader, runAsmVerifierClassLoader, true, new PrintWriter(output));
        }

        return bytecode;
    }
}

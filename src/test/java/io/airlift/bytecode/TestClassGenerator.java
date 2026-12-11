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

import com.google.common.collect.ImmutableList;
import io.airlift.bytecode.control.IfStatement;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.LimitExceededException;

import java.io.Serializable;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static com.google.common.io.MoreFiles.deleteRecursively;
import static com.google.common.io.RecursiveDeleteOption.ALLOW_INSECURE;
import static io.airlift.bytecode.Access.ABSTRACT;
import static io.airlift.bytecode.Access.FINAL;
import static io.airlift.bytecode.Access.INTERFACE;
import static io.airlift.bytecode.Access.PUBLIC;
import static io.airlift.bytecode.Access.STATIC;
import static io.airlift.bytecode.Access.a;
import static io.airlift.bytecode.ClassGenerator.classGenerator;
import static io.airlift.bytecode.Parameter.arg;
import static io.airlift.bytecode.ParameterizedType.type;
import static io.airlift.bytecode.expression.BytecodeExpressions.add;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantInt;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantNull;
import static io.airlift.bytecode.expression.BytecodeExpressions.lessThan;
import static io.airlift.bytecode.expression.BytecodeExpressions.newInstance;
import static java.nio.file.Files.createTempDirectory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestClassGenerator
{
    private static final int LARGE_METHOD_LOCALS = 300;
    static final int LARGE_METHOD_BRANCHES = 2000;

    @Test
    void testGenericInterfaceSignature()
    {
        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC, INTERFACE, ABSTRACT),
                "test/Values",
                type(Object.class),
                type(Iterable.class, String.class),
                type(Serializable.class));

        Class<?> clazz = classGenerator(getClass().getClassLoader()).defineClass(classDefinition, Object.class);
        assertThat(clazz.getGenericInterfaces())
                .extracting(Type::getTypeName)
                .containsExactly("java.lang.Iterable<java.lang.String>", "java.io.Serializable");
    }

    @Test
    void testDefineClasses()
            throws Exception
    {
        ClassDefinition first = new ClassDefinition(
                a(PUBLIC, FINAL),
                "test/First",
                type(Object.class));
        first.declareDefaultConstructor(a(PUBLIC));

        ClassDefinition second = new ClassDefinition(
                a(PUBLIC, FINAL),
                "test/Second",
                type(Object.class));
        second.declareDefaultConstructor(a(PUBLIC));

        // the classes reference each other, so they can only be generated together
        first.declareMethod(a(PUBLIC, STATIC), "createSecond", second.getType())
                .getBody()
                .append(newInstance(second.getType()).ret());
        second.declareMethod(a(PUBLIC, STATIC), "createFirst", first.getType())
                .getBody()
                .append(newInstance(first.getType()).ret());

        Map<String, Class<?>> classes = classGenerator(getClass().getClassLoader())
                .defineClasses(ImmutableList.of(first, second));

        assertThat(classes).containsOnlyKeys("test.First", "test.Second");
        assertThat(classes.get("test.First").getMethod("createSecond").invoke(null))
                .isInstanceOf(classes.get("test.Second"));
        assertThat(classes.get("test.Second").getMethod("createFirst").invoke(null))
                .isInstanceOf(classes.get("test.First"));
    }

    @Test
    void testGenerator()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC, FINAL),
                "test/Example",
                type(Object.class));

        Parameter argA = arg("a", int.class);
        Parameter argB = arg("b", int.class);

        MethodDefinition method = classDefinition.declareMethod(
                a(PUBLIC, STATIC),
                "add",
                type(int.class),
                ImmutableList.of(argA, argB));

        method.getBody()
                .append(add(argA, argB))
                .retInt();

        Path tempDir = createTempDirectory("test");

        try {
            StringWriter writer = new StringWriter();

            Class<?> clazz = classGenerator(getClass().getClassLoader())
                    .fakeLineNumbers(true)
                    .runAsmVerifier(true)
                    .dumpRawBytecode(true)
                    .outputTo(writer)
                    .dumpClassFilesTo(tempDir)
                    .defineClass(classDefinition, Object.class);

            Method add = clazz.getMethod("add", int.class, int.class);
            assertThat(add.invoke(null, 13, 42)).isEqualTo(55);

            assertThat(writer.toString())
                    .contains("00002 I I  : I I  :     IADD")
                    .contains("public final class test/Example {")
                    .contains("// declaration: int add(int, int)")
                    .contains("LINENUMBER 2002 L1");

            assertThat(tempDir.resolve("test/Example.class")).isRegularFile();
        }
        finally {
            deleteRecursively(tempDir, ALLOW_INSECURE);
        }
    }

    @Test
    void testCommonSuperClassOfGeneratedTypes()
            throws Exception
    {
        ClassDefinition marker = new ClassDefinition(a(PUBLIC, INTERFACE, ABSTRACT), "test/Marker", type(Object.class));
        ClassDefinition base = new ClassDefinition(a(PUBLIC), "test/Base", type(Object.class));
        base.declareDefaultConstructor(a(PUBLIC));
        ClassDefinition left = new ClassDefinition(a(PUBLIC), "test/Left", base.getType());
        left.declareDefaultConstructor(a(PUBLIC));
        ClassDefinition right = new ClassDefinition(a(PUBLIC), "test/Right", base.getType(), marker.getType());
        right.declareDefaultConstructor(a(PUBLIC));

        // the frame at the join of the two branches needs the common superclass of Left and Right
        MethodDefinition pick = base.declareMethod(a(PUBLIC, STATIC), "pick", base.getType(), arg("flag", boolean.class));
        Variable value = pick.getScope().declareVariable(base.getType(), "value");
        pick.getBody()
                .append(new IfStatement()
                        .condition(pick.getScope().getVariable("flag"))
                        .ifTrue(value.set(newInstance(left.getType())))
                        .ifFalse(value.set(newInstance(right.getType()))))
                .append(value.ret());

        Map<String, Class<?>> classes = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClasses(ImmutableList.of(marker, base, left, right));

        Method method = classes.get("test.Base").getMethod("pick", boolean.class);
        assertThat(method.invoke(null, true)).isExactlyInstanceOf(classes.get("test.Left"));
        assertThat(method.invoke(null, false)).isExactlyInstanceOf(classes.get("test.Right"));
    }

    @Test
    void testCommonSuperClassOfGeneratedAndJdkTypes()
            throws Exception
    {
        ClassDefinition customList = new ClassDefinition(a(PUBLIC, FINAL), "test/CustomList", type(AbstractList.class));
        customList.declareDefaultConstructor(a(PUBLIC));
        customList.declareMethod(a(PUBLIC), "get", type(Object.class), arg("index", int.class))
                .getBody()
                .append(constantNull(Object.class).ret());
        customList.declareMethod(a(PUBLIC), "size", type(int.class))
                .getBody()
                .append(constantInt(0).ret());

        ClassDefinition caller = new ClassDefinition(a(PUBLIC, FINAL), "test/ListPicker", type(Object.class));
        Parameter flag = arg("flag", boolean.class);

        // Join a generated AbstractList subclass with JDK LinkedList (exercises mixed generated/loaded branch of ClassInfo.isAssignableFrom)
        MethodDefinition pickMixed = caller.declareMethod(a(PUBLIC, STATIC), "pickMixed", type(List.class), flag);
        Variable mixedList = pickMixed.getScope().declareVariable(List.class, "list");
        pickMixed.getBody()
                .append(new IfStatement()
                        .condition(flag)
                        .ifTrue(mixedList.set(newInstance(customList.getType())))
                        .ifFalse(mixedList.set(newInstance(LinkedList.class))))
                .append(mixedList.ret());

        // Join two JDK bootstrap classes (exercises SmartClassWriter bootstrap java/ fast path)
        MethodDefinition pickJdk = caller.declareMethod(a(PUBLIC, STATIC), "pickJdk", type(List.class), flag);
        Variable jdkList = pickJdk.getScope().declareVariable(List.class, "list");
        pickJdk.getBody()
                .append(new IfStatement()
                        .condition(flag)
                        .ifTrue(jdkList.set(newInstance(ArrayList.class)))
                        .ifFalse(jdkList.set(newInstance(LinkedList.class))))
                .append(jdkList.ret());

        Map<String, Class<?>> classes = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClasses(ImmutableList.of(customList, caller));

        Class<?> customListClass = classes.get("test.CustomList");
        Class<?> callerClass = classes.get("test.ListPicker");
        assertThat(callerClass.getMethod("pickMixed", boolean.class).invoke(null, true)).isExactlyInstanceOf(customListClass);
        assertThat(callerClass.getMethod("pickMixed", boolean.class).invoke(null, false)).isExactlyInstanceOf(LinkedList.class);
        assertThat(callerClass.getMethod("pickJdk", boolean.class).invoke(null, true)).isExactlyInstanceOf(ArrayList.class);
        assertThat(callerClass.getMethod("pickJdk", boolean.class).invoke(null, false)).isExactlyInstanceOf(LinkedList.class);
    }

    @Test
    void testOmitDebugInfo()
            throws Exception
    {
        StringWriter control = new StringWriter();
        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .dumpRawBytecode(true)
                .outputTo(control)
                .defineClass(exampleWithDebugInfo(), Object.class);

        assertThat(clazz.getMethod("add", int.class, int.class).invoke(null, 13, 42)).isEqualTo(55);
        assertThat(control.toString())
                .contains("compiled from: Example.java")
                .contains("LINENUMBER 42")
                .contains("LOCALVARIABLE sum I");

        StringWriter stripped = new StringWriter();
        clazz = classGenerator(getClass().getClassLoader())
                .omitDebugInfo(true)
                .runAsmVerifier(true)
                .dumpRawBytecode(true)
                .outputTo(stripped)
                .defineClass(exampleWithDebugInfo(), Object.class);

        assertThat(clazz.getMethod("add", int.class, int.class).invoke(null, 13, 42)).isEqualTo(55);
        assertThat(stripped.toString())
                .doesNotContain("compiled from")
                .doesNotContain("LINENUMBER")
                .doesNotContain("LOCALVARIABLE");
    }

    @Test
    void testComputeLimits()
            throws Exception
    {
        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .defineClass(exampleWithLargeMethod("test/LargeMethodExample"), Object.class);
        assertThat(clazz.getMethod("count").invoke(null)).isEqualTo(LARGE_METHOD_BRANCHES);

        assertThatThrownBy(() -> classGenerator(getClass().getClassLoader())
                .computeLimits(1024 * 1024, Long.MAX_VALUE)
                .defineClass(exampleWithLargeMethod("test/LargeMethodExample"), Object.class))
                .isInstanceOf(CompilationException.class)
                .hasMessageContaining("LargeMethodExample")
                .cause()
                .isInstanceOf(LimitExceededException.class)
                .hasMessage("Too many allocated bytes");

        assertThatThrownBy(() -> classGenerator(getClass().getClassLoader())
                .computeLimits(Integer.MAX_VALUE, 1_000_000)
                .defineClass(exampleWithLargeMethod("test/LargeMethodExample"), Object.class))
                .isInstanceOf(CompilationException.class)
                .hasMessageContaining("LargeMethodExample")
                .cause()
                .isInstanceOf(LimitExceededException.class)
                .hasMessage("Too many operations");
    }

    /**
     * Computing frames for this method exceeds ASM's default limits (10 MB, 100M operations),
     * as each branch starts a basic block whose frame holds every local.
     */
    static ClassDefinition exampleWithLargeMethod(String className)
    {
        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC, FINAL),
                className,
                type(Object.class));

        MethodDefinition method = classDefinition.declareMethod(a(PUBLIC, STATIC), "count", type(int.class));
        Scope scope = method.getScope();
        BytecodeBlock body = method.getBody();

        List<Variable> locals = new ArrayList<>();
        for (int i = 0; i < LARGE_METHOD_LOCALS; i++) {
            locals.add(scope.declareVariable("local" + i, body, constantInt(0)));
        }
        Variable count = scope.declareVariable("count", body, constantInt(0));
        for (int i = 0; i < LARGE_METHOD_BRANCHES; i++) {
            body.append(new IfStatement()
                    .condition(lessThan(locals.get(i % LARGE_METHOD_LOCALS), constantInt(1)))
                    .ifTrue(count.increment()));
        }
        body.append(count.ret());

        return classDefinition;
    }

    private static ClassDefinition exampleWithDebugInfo()
    {
        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC, FINAL),
                "test/DebugExample",
                type(Object.class));
        classDefinition.visitSource("Example.java", null);

        Parameter argA = arg("a", int.class);
        Parameter argB = arg("b", int.class);

        MethodDefinition method = classDefinition.declareMethod(
                a(PUBLIC, STATIC),
                "add",
                type(int.class),
                ImmutableList.of(argA, argB));

        Variable sum = method.getScope().declareVariable(int.class, "sum");
        method.getBody()
                .visitLineNumber(42)
                .append(sum.set(add(argA, argB)))
                .append(sum.ret());

        return classDefinition;
    }
}

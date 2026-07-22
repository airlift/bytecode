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

import java.io.StringWriter;
import java.lang.reflect.Method;
import java.nio.file.Path;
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
import static io.airlift.bytecode.expression.BytecodeExpressions.newInstance;
import static java.nio.file.Files.createTempDirectory;
import static org.assertj.core.api.Assertions.assertThat;

class TestClassGenerator
{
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
        assertThat(method.invoke(null, true)).isInstanceOf(classes.get("test.Left"));
        assertThat(method.invoke(null, false)).isInstanceOf(classes.get("test.Right"));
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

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
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.airlift.bytecode.Access.ABSTRACT;
import static io.airlift.bytecode.Access.FINAL;
import static io.airlift.bytecode.Access.INTERFACE;
import static io.airlift.bytecode.Access.PUBLIC;
import static io.airlift.bytecode.Access.STATIC;
import static io.airlift.bytecode.Access.a;
import static io.airlift.bytecode.ClassGenerator.classGenerator;
import static io.airlift.bytecode.Parameter.arg;
import static io.airlift.bytecode.ParameterizedType.type;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestMethodDefinition
{
    @Test
    void testDuplicateMethods()
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC), "test/Overloads", type(Object.class));
        MethodDefinition first = new MethodDefinition(classDefinition, a(PUBLIC), "size", type(int.class), arg("values", type(List.class, String.class)));
        classDefinition.addMethod(first);
        MethodDefinition second = classDefinition.declareMethod(a(PUBLIC), "size", type(int.class), arg("value", String.class));

        // Return types, parameter names and generic arguments do not distinguish overloads.
        assertThatThrownBy(() -> classDefinition.declareMethod(a(PUBLIC), "size", type(long.class), arg("items", type(List.class, Integer.class))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Method with same name and signature already exists: size");
        assertThatThrownBy(() -> classDefinition.declareMethod(a(PUBLIC), "size", type(int.class), arg("value", String.class)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Method with same name and signature already exists: size");

        MethodDefinition third = classDefinition.declareMethod(a(PUBLIC), "length", type(int.class), arg("value", String.class));
        assertThat(classDefinition.getMethods()).containsExactly(first, second, third);
    }

    @Test
    void testSingleUseParameters()
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC), "test/Parameters", type(Object.class));
        Parameter id = arg("id", long.class);
        Parameter value = arg("value", String.class);
        MethodDefinition method = classDefinition.declareMethod(a(PUBLIC, STATIC), "lookup", type(String.class), Stream.of(id, value)::iterator);

        assertThat(method.getParameters()).containsExactly(id, value);
        assertThat(method.getScope().getVariables()).containsExactly(id, value);
        assertThat(method.getMethodDescriptor()).isEqualTo("(JLjava/lang/String;)Ljava/lang/String;");
    }

    @Test
    void testGenericMethodSignatures()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC, INTERFACE, ABSTRACT), "test/GenericMethods", type(Object.class));
        ParameterizedType strings = type(List.class, String.class);
        classDefinition.declareMethod(a(PUBLIC, ABSTRACT), "accept", type(void.class), arg("values", strings), arg("id", long.class));
        classDefinition.declareMethod(a(PUBLIC, ABSTRACT), "values", strings);

        Class<?> clazz = classGenerator(getClass().getClassLoader()).defineClass(classDefinition, Object.class);
        Method accept = clazz.getMethod("accept", List.class, long.class);
        assertThat(accept.getGenericParameterTypes()[0].getTypeName()).isEqualTo("java.util.List<java.lang.String>");
        assertThat(clazz.getMethod("values").getGenericReturnType().getTypeName()).isEqualTo("java.util.List<java.lang.String>");
    }

    @Test
    void testParameterAnnotations()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC), "test/ParameterAnnotations", type(Object.class));
        Parameter value = arg("value", String.class);
        MethodDefinition method = classDefinition.declareMethod(a(PUBLIC, STATIC), "read", type(String.class), arg("id", long.class), value);
        method.getBody().append(value.ret());

        assertThat(method.getParameterAnnotations(1)).isEmpty();
        assertThatThrownBy(() -> method.getParameterAnnotations(2)).isInstanceOf(IndexOutOfBoundsException.class);
        AnnotationDefinition valueAnnotation = method.declareParameterAnnotation(Deprecated.class, 1).setValue("since", "1.0");
        assertThat(method.getParameterAnnotations(0)).isEmpty();
        AnnotationDefinition idAnnotation = method.declareParameterAnnotation(type(Deprecated.class), 0).setValue("since", "2.0");
        assertThat(method.getParameterAnnotations(0)).containsExactly(idAnnotation);
        assertThat(method.getParameterAnnotations(1)).containsExactly(valueAnnotation);

        Class<?> clazz = classGenerator(getClass().getClassLoader()).defineClass(classDefinition, Object.class);
        Method read = clazz.getMethod("read", long.class, String.class);
        assertThat(read.getParameters()[0].getAnnotation(Deprecated.class).since()).isEqualTo("2.0");
        assertThat(read.getParameters()[1].getAnnotation(Deprecated.class).since()).isEqualTo("1.0");
    }

    @Test
    void testParameterSlotLimit()
    {
        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC, FINAL),
                "test/ParameterSlots",
                type(Object.class));

        // 127 long parameters use 254 slots, plus one slot for "this"
        List<Parameter> longs = IntStream.range(0, 127)
                .mapToObj(i -> arg("p" + i, long.class))
                .collect(toImmutableList());

        assertThatCode(() -> classDefinition.declareMethod(a(PUBLIC), "instanceAtLimit", type(void.class), longs))
                .doesNotThrowAnyException();

        List<Parameter> tooMany = ImmutableList.<Parameter>builder()
                .addAll(longs)
                .add(arg("extra", int.class))
                .build();

        assertThatThrownBy(() -> classDefinition.declareMethod(a(PUBLIC), "instanceOverLimit", type(void.class), tooMany))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("256 slots used");

        // a static method does not use a slot for "this"
        assertThatCode(() -> classDefinition.declareMethod(a(PUBLIC, STATIC), "staticAtLimit", type(void.class), tooMany))
                .doesNotThrowAnyException();
    }

    @Test
    void testToSourceString()
    {
        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC),
                "test/Example",
                type(Object.class));

        MethodDefinition method = classDefinition.declareMethod(
                a(PUBLIC, STATIC),
                "add",
                type(int.class),
                ImmutableList.of(arg("a", int.class), arg("b", int.class)));

        assertThat(method.toSourceString()).isEqualTo("public static int add(int a, int b)");
    }
}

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
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static io.airlift.bytecode.Access.FINAL;
import static io.airlift.bytecode.Access.PUBLIC;
import static io.airlift.bytecode.Access.STATIC;
import static io.airlift.bytecode.Access.a;
import static io.airlift.bytecode.ClassGenerator.classGenerator;
import static io.airlift.bytecode.Parameter.arg;
import static io.airlift.bytecode.ParameterizedType.type;
import static io.airlift.bytecode.expression.BytecodeExpressions.add;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantInt;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestMethodGenerationContext
{
    @Test
    void testManyVariables()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC, FINAL),
                "test/ManyVariablesExample",
                type(Object.class));

        List<Parameter> parameters = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            parameters.add(arg("param" + i, long.class));
        }

        MethodDefinition method = classDefinition.declareMethod(
                a(PUBLIC, STATIC),
                "sumAll",
                type(long.class),
                parameters);

        Scope scope = method.getScope();
        Variable accumulator = scope.declareVariable(long.class, "accumulator");
        method.getBody().append(accumulator.set(constantLong(0L)));
        for (Parameter parameter : parameters) {
            method.getBody().append(accumulator.set(add(accumulator, parameter)));
        }
        Variable tempLong = scope.createTempVariable(long.class);
        Variable tempInt = scope.createTempVariable(int.class);
        method.getBody()
                .append(tempLong.set(constantLong(10L)))
                .append(tempInt.set(constantInt(5)))
                .append(accumulator.set(add(accumulator, tempLong)))
                .append(accumulator.set(add(accumulator, tempInt.cast(long.class))))
                .append(accumulator.ret());

        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClass(classDefinition, Object.class);

        Class<?>[] parameterClasses = new Class<?>[12];
        Object[] arguments = new Object[12];
        for (int i = 0; i < 12; i++) {
            parameterClasses[i] = long.class;
            arguments[i] = (long) (i + 1);
        }
        Method sumAll = clazz.getMethod("sumAll", parameterClasses);
        // sum(1..12) = 78, + 10 + 5 = 93
        assertThat(sumAll.invoke(null, arguments)).isEqualTo(93L);
    }

    @Test
    void testNestedScopes()
    {
        Scope outerScope = new Scope(Optional.empty(), ImmutableList.of());
        Variable outerVar = outerScope.declareVariable(int.class, "outerVar");

        Scope innerScope = new Scope(Optional.empty(), ImmutableList.of(arg("innerParam", long.class)));
        List<Variable> innerVariables = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            innerVariables.add(innerScope.declareVariable(int.class, "innerVar" + i));
        }

        MethodVisitor noopVisitor = new MethodVisitor(Opcodes.ASM9) {};
        MethodGenerationContext context = new MethodGenerationContext(noopVisitor);

        context.enterScope(outerScope);
        assertThat(context.getVariableSlot(outerVar)).isEqualTo(0);

        context.enterScope(innerScope);
        assertThat(context.getVariableSlot(outerVar)).isEqualTo(0);
        assertThat(context.getVariableSlot(innerScope.getVariable("innerParam"))).isEqualTo(1);
        for (int i = 0; i < innerVariables.size(); i++) {
            assertThat(context.getVariableSlot(innerVariables.get(i))).isEqualTo(3 + i);
        }

        context.exitScope(innerScope);
        assertThat(context.getVariableSlot(outerVar)).isEqualTo(0);
        for (Variable innerVariable : innerVariables) {
            assertThatThrownBy(() -> context.getVariableSlot(innerVariable))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        context.exitScope(outerScope);
        assertThatThrownBy(() -> context.getVariableSlot(outerVar))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void testVariableSubclassGetBytecodeOverride()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC, FINAL), "test/VariableOverride", type(Object.class));
        Parameter backing = arg("backing", int.class);
        MethodDefinition method = classDefinition.declareMethod(a(PUBLIC, STATIC), "readAlias", type(int.class), backing);

        Variable alias = new Variable("alias", type(int.class))
        {
            @Override
            public BytecodeNode getBytecode(MethodGenerationContext generationContext)
            {
                return backing.getBytecode(generationContext);
            }
        };

        method.getBody().append(alias.ret());

        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClass(classDefinition, Object.class);
        assertThat(clazz.getMethod("readAlias", int.class).invoke(null, 42)).isEqualTo(42);
    }
}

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
package io.airlift.bytecode.expression;

import io.airlift.bytecode.BytecodeBlock;
import io.airlift.bytecode.ClassDefinition;
import io.airlift.bytecode.MethodDefinition;
import io.airlift.bytecode.Parameter;
import io.airlift.bytecode.Variable;
import io.airlift.bytecode.control.DoWhileLoop;
import io.airlift.bytecode.control.IfStatement;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import static io.airlift.bytecode.Access.FINAL;
import static io.airlift.bytecode.Access.PUBLIC;
import static io.airlift.bytecode.Access.STATIC;
import static io.airlift.bytecode.Access.a;
import static io.airlift.bytecode.ClassGenerator.classGenerator;
import static io.airlift.bytecode.Parameter.arg;
import static io.airlift.bytecode.ParameterizedType.type;
import static io.airlift.bytecode.expression.BytecodeExpressionAssertions.assertBytecodeExpression;
import static io.airlift.bytecode.expression.BytecodeExpressions.and;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantFalse;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantInt;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantTrue;
import static io.airlift.bytecode.expression.BytecodeExpressions.greaterThan;
import static io.airlift.bytecode.expression.BytecodeExpressions.lessThanOrEqual;
import static io.airlift.bytecode.expression.BytecodeExpressions.not;
import static io.airlift.bytecode.expression.BytecodeExpressions.or;
import static org.assertj.core.api.Assertions.assertThat;

class TestLogicalBytecodeExpression
{
    @SuppressWarnings("PointlessBooleanExpression")
    @Test
    void testAnd()
            throws Exception
    {
        assertBytecodeExpression(and(constantTrue(), constantTrue()), true && true, "(true && true)");
        assertBytecodeExpression(and(constantTrue(), constantFalse()), true && false, "(true && false)");
        assertBytecodeExpression(and(constantFalse(), constantTrue()), false && true, "(false && true)");
        assertBytecodeExpression(and(constantFalse(), constantFalse()), false && false, "(false && false)");
    }

    @SuppressWarnings("PointlessBooleanExpression")
    @Test
    void testOr()
            throws Exception
    {
        assertBytecodeExpression(or(constantTrue(), constantTrue()), true || true, "(true || true)");
        assertBytecodeExpression(or(constantTrue(), constantFalse()), true || false, "(true || false)");
        assertBytecodeExpression(or(constantFalse(), constantTrue()), false || true, "(false || true)");
        assertBytecodeExpression(or(constantFalse(), constantFalse()), false || false, "(false || false)");
    }

    @SuppressWarnings("PointlessBooleanExpression")
    @Test
    void testNot()
            throws Exception
    {
        assertBytecodeExpression(not(constantTrue()), !true, "(!true)");
        assertBytecodeExpression(not(constantFalse()), !false, "(!false)");
    }

    @Test
    void testShortCircuitObservableRightOperand()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC, FINAL), "test/ShortCircuitObservable", type(Object.class));

        Parameter left = arg("left", boolean.class);
        Parameter rightTrueLimit = arg("rightTrueLimit", int.class);
        Parameter counter = arg("counter", AtomicInteger.class);
        BytecodeExpression countedRight = lessThanOrEqual(
                counter.invoke("incrementAndGet", int.class),
                rightTrueLimit);

        MethodDefinition ifAnd = classDefinition.declareMethod(a(PUBLIC, STATIC), "ifAnd", type(boolean.class), left, rightTrueLimit, counter);
        ifAnd.getBody().append(new IfStatement()
                .condition(and(left, countedRight))
                .ifTrue(constantTrue().ret())
                .ifFalse(constantFalse().ret()));

        MethodDefinition ifOr = classDefinition.declareMethod(a(PUBLIC, STATIC), "ifOr", type(boolean.class), left, rightTrueLimit, counter);
        ifOr.getBody().append(new IfStatement()
                .condition(or(left, countedRight))
                .ifTrue(constantTrue().ret())
                .ifFalse(constantFalse().ret()));

        MethodDefinition doWhileAnd = classDefinition.declareMethod(a(PUBLIC, STATIC), "doWhileAnd", type(int.class), left, rightTrueLimit, counter);
        Variable andIterations = doWhileAnd.getScope().declareVariable(int.class, "iterations");
        doWhileAnd.getBody()
                .append(andIterations.set(constantInt(0)))
                .append(new DoWhileLoop()
                        .body(andIterations.increment())
                        .condition(and(left, countedRight)))
                .append(andIterations.ret());

        MethodDefinition doWhileOr = classDefinition.declareMethod(a(PUBLIC, STATIC), "doWhileOr", type(int.class), left, rightTrueLimit, counter);
        Variable orIterations = doWhileOr.getScope().declareVariable(int.class, "iterations");
        Variable activeLeft = doWhileOr.getScope().declareVariable(boolean.class, "activeLeft");
        doWhileOr.getBody()
                .append(orIterations.set(constantInt(0)))
                .append(activeLeft.set(left))
                .append(new DoWhileLoop()
                        .body(new BytecodeBlock()
                                .append(orIterations.increment())
                                .append(new IfStatement()
                                        .condition(greaterThan(orIterations, constantInt(1)))
                                        .ifTrue(activeLeft.set(constantFalse()))))
                        .condition(or(activeLeft, countedRight)))
                .append(orIterations.ret());

        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClass(classDefinition, Object.class);

        Method ifAndMethod = clazz.getMethod("ifAnd", boolean.class, int.class, AtomicInteger.class);
        Method ifOrMethod = clazz.getMethod("ifOr", boolean.class, int.class, AtomicInteger.class);
        Method doWhileAndMethod = clazz.getMethod("doWhileAnd", boolean.class, int.class, AtomicInteger.class);
        Method doWhileOrMethod = clazz.getMethod("doWhileOr", boolean.class, int.class, AtomicInteger.class);

        // IfStatement AND (emitJumpIfFalse)
        AtomicInteger evaluations = new AtomicInteger();
        assertThat(ifAndMethod.invoke(null, false, 1, evaluations)).isEqualTo(false);
        assertThat(evaluations.get()).isEqualTo(0);

        evaluations.set(0);
        assertThat(ifAndMethod.invoke(null, true, 1, evaluations)).isEqualTo(true);
        assertThat(evaluations.get()).isEqualTo(1);

        evaluations.set(0);
        assertThat(ifAndMethod.invoke(null, true, 0, evaluations)).isEqualTo(false);
        assertThat(evaluations.get()).isEqualTo(1);

        // IfStatement OR (emitJumpIfFalse)
        evaluations.set(0);
        assertThat(ifOrMethod.invoke(null, true, 0, evaluations)).isEqualTo(true);
        assertThat(evaluations.get()).isEqualTo(0);

        evaluations.set(0);
        assertThat(ifOrMethod.invoke(null, false, 1, evaluations)).isEqualTo(true);
        assertThat(evaluations.get()).isEqualTo(1);

        evaluations.set(0);
        assertThat(ifOrMethod.invoke(null, false, 0, evaluations)).isEqualTo(false);
        assertThat(evaluations.get()).isEqualTo(1);

        // DoWhileLoop AND (emitJumpIfTrue)
        evaluations.set(0);
        assertThat(doWhileAndMethod.invoke(null, false, 1, evaluations)).isEqualTo(1);
        assertThat(evaluations.get()).isEqualTo(0);

        evaluations.set(0);
        assertThat(doWhileAndMethod.invoke(null, true, 0, evaluations)).isEqualTo(1);
        assertThat(evaluations.get()).isEqualTo(1);

        evaluations.set(0);
        assertThat(doWhileAndMethod.invoke(null, true, 1, evaluations)).isEqualTo(2);
        assertThat(evaluations.get()).isEqualTo(2);

        // DoWhileLoop OR (emitJumpIfTrue)
        evaluations.set(0);
        assertThat(doWhileOrMethod.invoke(null, true, 0, evaluations)).isEqualTo(2);
        assertThat(evaluations.get()).isEqualTo(1);

        evaluations.set(0);
        assertThat(doWhileOrMethod.invoke(null, false, 0, evaluations)).isEqualTo(1);
        assertThat(evaluations.get()).isEqualTo(1);

        evaluations.set(0);
        assertThat(doWhileOrMethod.invoke(null, false, 1, evaluations)).isEqualTo(2);
        assertThat(evaluations.get()).isEqualTo(2);
    }
}

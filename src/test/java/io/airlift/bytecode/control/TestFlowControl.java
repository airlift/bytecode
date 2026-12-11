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
package io.airlift.bytecode.control;

import com.google.common.collect.ImmutableList;
import io.airlift.bytecode.BytecodeBlock;
import io.airlift.bytecode.ClassDefinition;
import io.airlift.bytecode.MethodDefinition;
import io.airlift.bytecode.MethodGenerationContext;
import io.airlift.bytecode.Parameter;
import io.airlift.bytecode.Scope;
import io.airlift.bytecode.Variable;
import io.airlift.bytecode.control.TryCatch.CatchBlock;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.reflect.Method;

import static io.airlift.bytecode.Access.FINAL;
import static io.airlift.bytecode.Access.PUBLIC;
import static io.airlift.bytecode.Access.STATIC;
import static io.airlift.bytecode.Access.a;
import static io.airlift.bytecode.ClassGenerator.classGenerator;
import static io.airlift.bytecode.Parameter.arg;
import static io.airlift.bytecode.ParameterizedType.type;
import static io.airlift.bytecode.expression.BytecodeExpressions.add;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantFalse;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantInt;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantTrue;
import static io.airlift.bytecode.expression.BytecodeExpressions.equal;
import static io.airlift.bytecode.expression.BytecodeExpressions.greaterThanOrEqual;
import static io.airlift.bytecode.expression.BytecodeExpressions.lessThan;
import static io.airlift.bytecode.expression.BytecodeExpressions.newInstance;
import static org.assertj.core.api.Assertions.assertThat;

class TestFlowControl
{
    @Test
    void testLoopsAndSwitch()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC, FINAL), "test/FlowControlLoops", type(Object.class));

        Parameter limit = arg("limit", int.class);
        MethodDefinition loopSum = classDefinition.declareMethod(a(PUBLIC, STATIC), "loopSum", type(int.class), limit);
        Scope scope = loopSum.getScope();
        Variable sum = scope.declareVariable(int.class, "sum");
        Variable index = scope.declareVariable(int.class, "index");
        Variable forIterations = scope.declareVariable(int.class, "forIterations");
        BytecodeBlock body = loopSum.getBody();
        body.append(sum.set(constantInt(0)));
        body.append(forIterations.set(constantInt(0)));

        // ForLoop with continue (skip index == 2) and break (stop at index == 4)
        ForLoop forLoop = new ForLoop()
                .initialize(index.set(constantInt(0)))
                .condition(lessThan(index, limit))
                .update(index.increment());
        forLoop.body()
                .append(forIterations.increment())
                // Guard against infinite loop if a misplaced continue label skips the update
                .append(new IfStatement()
                        .condition(greaterThanOrEqual(forIterations, constantInt(10)))
                        .ifTrue(constantInt(-1).ret()))
                .append(new IfStatement()
                        .condition(equal(index, constantInt(2)))
                        .ifTrue(new BytecodeBlock().gotoLabel(forLoop.getContinueLabel())))
                .append(new IfStatement()
                        .condition(equal(index, constantInt(4)))
                        .ifTrue(new BytecodeBlock().gotoLabel(forLoop.getEndLabel())))
                .append(sum.set(add(sum, index)));
        body.append(forLoop);

        // WhileLoop
        body.append(index.set(constantInt(0)));
        body.append(new WhileLoop()
                .condition(lessThan(index, limit))
                .body(new BytecodeBlock()
                        .append(sum.set(add(sum, constantInt(1))))
                        .append(index.increment())));

        // DoWhileLoop with continue (skip adding at index == 2) and break (stop at index == 4)
        body.append(index.set(constantInt(0)));
        DoWhileLoop doWhileLoop = new DoWhileLoop()
                .condition(lessThan(index, limit));
        doWhileLoop.body()
                .append(index.increment())
                .append(new IfStatement()
                        .condition(equal(index, constantInt(2)))
                        .ifTrue(new BytecodeBlock().gotoLabel(doWhileLoop.getContinueLabel())))
                .append(new IfStatement()
                        .condition(equal(index, constantInt(4)))
                        .ifTrue(new BytecodeBlock().gotoLabel(doWhileLoop.getEndLabel())))
                .append(sum.set(add(sum, constantInt(10))));
        body.append(doWhileLoop);

        SwitchStatement switchStatement = SwitchStatement.switchBuilder()
                .expression(limit)
                .addCase(5, sum.set(add(sum, constantInt(100))))
                .defaultCase(sum.set(add(sum, constantInt(1))))
                .build();
        body.append(switchStatement);
        body.append(sum.ret());

        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClass(classDefinition, Object.class);

        Method loopSumMethod = clazz.getMethod("loopSum", int.class);
        // limit=5: for=(0+1+3=4), while=5, doWhile=(1,skip 2,3,break at 4 -> 2*10=20), switch=+100 => 129
        assertThat(loopSumMethod.invoke(null, 5)).isEqualTo(129);
        // limit=0: for=0, while=0, doWhile=(1 -> +10), switch=+1 => 11
        assertThat(loopSumMethod.invoke(null, 0)).isEqualTo(11);
        // limit=2: for=(0+1=1), while=2, doWhile=(1 -> +10, continue at 2 exits on condition), switch=+1 => 14
        assertThat(loopSumMethod.invoke(null, 2)).isEqualTo(14);
    }

    @Test
    void testTryCatchTypedAndCatchAllHandlers()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC, FINAL), "test/FlowControlTryCatch", type(Object.class));
        Parameter mode = arg("mode", int.class);
        MethodDefinition method = classDefinition.declareMethod(a(PUBLIC, STATIC), "run", type(int.class), mode);

        BytecodeBlock tryBlock = new BytecodeBlock()
                .append(new IfStatement()
                        .condition(equal(mode, constantInt(1)))
                        .ifTrue(new BytecodeBlock()
                                .append(newInstance(IllegalArgumentException.class))
                                .throwObject()))
                .append(new IfStatement()
                        .condition(equal(mode, constantInt(2)))
                        .ifTrue(new BytecodeBlock()
                                .append(newInstance(IllegalStateException.class))
                                .throwObject()))
                .append(constantInt(100).ret());

        BytecodeBlock typedHandler = new BytecodeBlock()
                .pop()
                .append(constantInt(200).ret());

        BytecodeBlock catchAllHandler = new BytecodeBlock()
                .pop()
                .append(constantInt(300).ret());

        method.getBody().append(new TryCatch(
                tryBlock,
                ImmutableList.of(
                        new CatchBlock(typedHandler, ImmutableList.of(type(IllegalArgumentException.class))),
                        new CatchBlock(catchAllHandler, ImmutableList.of()))));

        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClass(classDefinition, Object.class);

        Method run = clazz.getMethod("run", int.class);
        assertThat(run.invoke(null, 0)).isEqualTo(100);
        assertThat(run.invoke(null, 1)).isEqualTo(200);
        assertThat(run.invoke(null, 2)).isEqualTo(300);
    }

    @Test
    void testBytecodeBlockSubclassAcceptOverride()
            throws Exception
    {
        ClassDefinition classDefinition = new ClassDefinition(a(PUBLIC, FINAL), "test/BlockAcceptOverride", type(Object.class));

        MethodDefinition ifMethod = classDefinition.declareMethod(a(PUBLIC, STATIC), "evalIf", type(boolean.class));
        BytecodeBlock customFalseBlock = new BytecodeBlock()
        {
            @Override
            public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
            {
                visitor.visitInsn(Opcodes.ICONST_0);
            }
        };
        customFalseBlock.append(constantTrue());
        ifMethod.getBody().append(new IfStatement()
                .condition(customFalseBlock)
                .ifTrue(constantTrue().ret())
                .ifFalse(constantFalse().ret()));

        MethodDefinition loopMethod = classDefinition.declareMethod(a(PUBLIC, STATIC), "evalDoWhile", type(int.class));
        Variable iterations = loopMethod.getScope().declareVariable(int.class, "iterations");
        BytecodeBlock customLoopFalseBlock = new BytecodeBlock()
        {
            @Override
            public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
            {
                visitor.visitInsn(Opcodes.ICONST_0);
            }
        };
        customLoopFalseBlock.append(constantTrue());
        loopMethod.getBody()
                .append(iterations.set(constantInt(0)))
                .append(new DoWhileLoop()
                        .body(new BytecodeBlock()
                                .append(iterations.increment())
                                // Guard against infinite loop if the accept override is ever bypassed
                                .append(new IfStatement()
                                        .condition(greaterThanOrEqual(iterations, constantInt(2)))
                                        .ifTrue(iterations.ret())))
                        .condition(customLoopFalseBlock))
                .append(iterations.ret());

        Class<?> clazz = classGenerator(getClass().getClassLoader())
                .runAsmVerifier(true)
                .defineClass(classDefinition, Object.class);
        assertThat(clazz.getMethod("evalIf").invoke(null)).isEqualTo(false);
        assertThat(clazz.getMethod("evalDoWhile").invoke(null)).isEqualTo(1);
    }
}

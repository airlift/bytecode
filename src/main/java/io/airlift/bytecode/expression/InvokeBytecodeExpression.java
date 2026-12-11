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

import com.google.common.collect.ImmutableList;
import io.airlift.bytecode.BytecodeNode;
import io.airlift.bytecode.MethodGenerationContext;
import io.airlift.bytecode.ParameterizedType;
import jakarta.annotation.Nullable;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static io.airlift.bytecode.MethodDefinition.methodDescription;
import static io.airlift.bytecode.instruction.InvokeInstruction.checkUnqualifiedName;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

class InvokeBytecodeExpression
        extends BytecodeExpression
{
    public static InvokeBytecodeExpression createInvoke(
            BytecodeExpression instance,
            String methodName,
            ParameterizedType returnType,
            Iterable<ParameterizedType> parameterTypes,
            Iterable<? extends BytecodeExpression> parameters)
    {
        return new InvokeBytecodeExpression(
                requireNonNull(instance, "instance is null"),
                instance.getType(),
                requireNonNull(methodName, "methodName is null"),
                requireNonNull(returnType, "returnType is null"),
                requireNonNull(parameterTypes, "parameterTypes is null"),
                requireNonNull(parameters, "parameters is null"));
    }

    @Nullable
    private final BytecodeExpression instance;
    private final ParameterizedType methodTargetType;
    private final String methodName;
    private final ParameterizedType returnType;
    private final List<BytecodeExpression> parameters;
    private final ImmutableList<ParameterizedType> parameterTypes;
    // cache of deterministic computation; the benign race is harmless
    @Nullable
    private String methodDescriptor;

    public InvokeBytecodeExpression(
            @Nullable BytecodeExpression instance,
            ParameterizedType methodTargetType,
            String methodName,
            ParameterizedType returnType,
            Iterable<ParameterizedType> parameterTypes,
            Iterable<? extends BytecodeExpression> parameters)
    {
        super(requireNonNull(returnType, "returnType is null"));
        checkArgument(instance == null || !instance.getType().isPrimitive(), "Type %s does not have methods", getType());
        this.instance = instance;
        this.methodTargetType = requireNonNull(methodTargetType, "methodTargetType is null");
        this.methodName = requireNonNull(methodName, "methodName is null");
        this.returnType = returnType;
        this.parameterTypes = ImmutableList.copyOf(requireNonNull(parameterTypes, "parameterTypes is null"));
        this.parameters = ImmutableList.copyOf(requireNonNull(parameters, "parameters is null"));
    }

    @Override
    protected void emitBytecode(MethodVisitor visitor, MethodGenerationContext generationContext)
    {
        checkUnqualifiedName(methodName);
        if (instance != null) {
            instance.accept(visitor, generationContext);
        }

        for (int i = 0, size = parameters.size(); i < size; i++) {
            parameters.get(i).accept(visitor, generationContext);
        }

        String descriptor = methodDescriptor;
        if (descriptor == null) {
            descriptor = methodDescription(returnType, parameterTypes);
            methodDescriptor = descriptor;
        }

        int opcode;
        boolean isInterface;
        if (instance == null) {
            opcode = Opcodes.INVOKESTATIC;
            isInterface = methodTargetType.isInterface();
        }
        else if (instance.getType().isInterface()) {
            opcode = Opcodes.INVOKEINTERFACE;
            isInterface = true;
        }
        else {
            opcode = Opcodes.INVOKEVIRTUAL;
            isInterface = methodTargetType.isInterface();
        }
        visitor.visitMethodInsn(opcode, methodTargetType.getClassName(), methodName, descriptor, isInterface);
    }

    @Override
    public BytecodeNode getBytecode(MethodGenerationContext generationContext)
    {
        return emitAsBytecodeNode();
    }

    @Override
    protected String formatOneLine()
    {
        if (instance == null) {
            return methodTargetType.getSimpleName() + "." + methodName + "(" + parameters.stream().map(Object::toString).collect(joining(", ")) + ")";
        }

        return instance + "." + methodName + "(" + parameters.stream().map(Object::toString).collect(joining(", ")) + ")";
    }

    @Override
    public List<BytecodeNode> getChildNodes()
    {
        ImmutableList.Builder<BytecodeNode> children = ImmutableList.builder();
        if (instance != null) {
            children.add(instance);
        }
        children.addAll(parameters);
        return children.build();
    }
}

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

import static io.airlift.bytecode.MethodDefinition.methodDescription;
import static io.airlift.bytecode.ParameterizedType.type;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

class NewInstanceBytecodeExpression
        extends BytecodeExpression
{
    private final List<BytecodeExpression> parameters;
    private final ImmutableList<ParameterizedType> parameterTypes;
    // cache of deterministic computation; the benign race is harmless
    @Nullable
    private String constructorDescriptor;

    public NewInstanceBytecodeExpression(
            ParameterizedType type,
            Iterable<ParameterizedType> parameterTypes,
            Iterable<? extends BytecodeExpression> parameters)
    {
        super(type);
        this.parameterTypes = ImmutableList.copyOf(requireNonNull(parameterTypes, "parameterTypes is null"));
        this.parameters = ImmutableList.copyOf(requireNonNull(parameters, "parameters is null"));
    }

    @Override
    protected void emitBytecode(MethodVisitor visitor, MethodGenerationContext generationContext)
    {
        String className = getType().getClassName();
        visitor.visitTypeInsn(Opcodes.NEW, className);
        visitor.visitInsn(Opcodes.DUP);
        for (int i = 0, size = parameters.size(); i < size; i++) {
            parameters.get(i).accept(visitor, generationContext);
        }
        String descriptor = constructorDescriptor;
        if (descriptor == null) {
            descriptor = methodDescription(type(void.class), parameterTypes);
            constructorDescriptor = descriptor;
        }
        visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, className, "<init>", descriptor, false);
    }

    @Override
    public BytecodeNode getBytecode(MethodGenerationContext generationContext)
    {
        return emitAsBytecodeNode();
    }

    @Override
    protected String formatOneLine()
    {
        return "new " + getType().getSimpleName() + "(" + parameters.stream().map(Object::toString).collect(joining(", ")) + ")";
    }

    @Override
    public List<BytecodeNode> getChildNodes()
    {
        return ImmutableList.copyOf(parameters);
    }
}

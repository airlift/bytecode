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
import static io.airlift.bytecode.ArrayOpCode.getArrayOpCode;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantInt;
import static io.airlift.bytecode.instruction.Constant.emitInt;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

class NewArrayBytecodeExpression
        extends BytecodeExpression
{
    private final BytecodeExpression length;
    private final ParameterizedType elementType;

    @Nullable
    private final List<BytecodeExpression> elements;

    public NewArrayBytecodeExpression(ParameterizedType type, int length)
    {
        this(type, constantInt(length));
    }

    public NewArrayBytecodeExpression(ParameterizedType type, BytecodeExpression length)
    {
        this(type, length, null);
    }

    public NewArrayBytecodeExpression(ParameterizedType type, List<BytecodeExpression> elements)
    {
        this(type, constantInt(elements.size()), elements);
    }

    private NewArrayBytecodeExpression(ParameterizedType type, BytecodeExpression length, List<BytecodeExpression> elements)
    {
        super(type);
        requireNonNull(type, "type is null");
        checkArgument(type.getArrayComponentType() != null, "type %s must be array type", type);
        this.elementType = type.getArrayComponentType();
        this.length = requireNonNull(length, "length is null");
        this.elements = (elements == null) ? null : ImmutableList.copyOf(elements);
    }

    @Override
    protected void emitBytecode(MethodVisitor visitor, MethodGenerationContext generationContext)
    {
        length.accept(visitor, generationContext);
        if (elementType.isPrimitive()) {
            visitor.visitIntInsn(Opcodes.NEWARRAY, getArrayOpCode(elementType).getAtype());
        }
        else {
            visitor.visitTypeInsn(Opcodes.ANEWARRAY, elementType.getClassName());
        }
        if (elements != null) {
            int storeOpcode = getArrayOpCode(elementType).getStore().getOpCode();
            for (int i = 0, size = elements.size(); i < size; i++) {
                visitor.visitInsn(Opcodes.DUP);
                emitInt(visitor, i);
                elements.get(i).accept(visitor, generationContext);
                visitor.visitInsn(storeOpcode);
            }
        }
    }

    @Override
    public BytecodeNode getBytecode(MethodGenerationContext generationContext)
    {
        return emitAsBytecodeNode();
    }

    @Override
    protected String formatOneLine()
    {
        if (elements == null) {
            return "new " + elementType.getSimpleName() + "[" + length + "]";
        }
        return "new " + elementType.getSimpleName() + "[] {" + elements.stream().map(Object::toString).collect(joining(", ")) + "}";
    }

    @Override
    public List<BytecodeNode> getChildNodes()
    {
        return ImmutableList.of();
    }
}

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
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.primitives.Primitives.wrap;
import static io.airlift.bytecode.ParameterizedType.type;
import static java.util.Objects.requireNonNull;

class CastBytecodeExpression
        extends BytecodeExpression
{
    private static final ParameterizedType OBJECT_TYPE = type(Object.class);
    private static final int NO_OPCODE = -1;

    private final BytecodeExpression instance;
    private final TypeKind sourceKind;
    private final TypeKind targetKind;
    private final int firstOpcode;
    private final int secondOpcode;

    public CastBytecodeExpression(BytecodeExpression instance, ParameterizedType type)
    {
        super(type);

        this.instance = requireNonNull(instance, "instance is null");

        ParameterizedType sourceType = instance.getType();
        checkArgument(type.getPrimitiveType() != void.class, "Type %s can not be cast to %s", sourceType, type);

        this.sourceKind = getTypeKind(sourceType);
        this.targetKind = getTypeKind(type);

        int op1 = NO_OPCODE;
        int op2 = NO_OPCODE;
        switch (sourceKind) {
            case PRIMITIVE -> {
                switch (targetKind) {
                    case PRIMITIVE -> {
                        Class<?> sourcePrimitive = sourceType.getPrimitiveType();
                        Class<?> targetPrimitive = type.getPrimitiveType();
                        validatePrimitiveCast(sourcePrimitive, targetPrimitive);
                        op1 = firstPrimitiveCastOpcode(sourcePrimitive, targetPrimitive);
                        op2 = secondPrimitiveCastOpcode(sourcePrimitive, targetPrimitive);
                    }
                    case BOXED_PRIMITIVE -> checkArgument(sourceType.getPrimitiveType() == unwrapPrimitiveType(type), "Type %s can not be cast to %s", sourceType, type);
                    case OTHER -> checkArgument(OBJECT_TYPE.equals(type), "Type %s can not be cast to %s", sourceType, type);
                }
            }
            case BOXED_PRIMITIVE -> {
                switch (targetKind) {
                    case PRIMITIVE -> checkArgument(unwrapPrimitiveType(sourceType) == type.getPrimitiveType(), "Type %s can not be cast to %s", sourceType, type);
                    case BOXED_PRIMITIVE -> checkArgument(sourceType.equals(type), "Type %s can not be cast to %s", sourceType, type);
                    case OTHER -> {}
                }
            }
            case OTHER -> {
                switch (targetKind) {
                    case PRIMITIVE -> checkArgument(OBJECT_TYPE.equals(sourceType), "Type %s can not be cast to %s", sourceType, type);
                    case BOXED_PRIMITIVE, OTHER -> {}
                }
            }
        }
        this.firstOpcode = op1;
        this.secondOpcode = op2;
    }

    @Override
    protected void emitBytecode(MethodVisitor visitor, MethodGenerationContext generationContext)
    {
        instance.accept(visitor, generationContext);
        ParameterizedType sourceType = instance.getType();
        ParameterizedType targetType = getType();
        switch (sourceKind) {
            case PRIMITIVE -> {
                switch (targetKind) {
                    case PRIMITIVE -> {
                        if (firstOpcode != NO_OPCODE) {
                            visitor.visitInsn(firstOpcode);
                            if (secondOpcode != NO_OPCODE) {
                                visitor.visitInsn(secondOpcode);
                            }
                        }
                    }
                    case BOXED_PRIMITIVE -> visitor.visitMethodInsn(
                            Opcodes.INVOKESTATIC,
                            targetType.getClassName(),
                            "valueOf",
                            "(" + sourceType.getType() + ")" + targetType.getType(),
                            false);
                    case OTHER -> {
                        Class<?> sourceClass = sourceType.getPrimitiveType();
                        ParameterizedType wrapped = type(wrap(sourceClass));
                        visitor.visitMethodInsn(
                                Opcodes.INVOKESTATIC,
                                wrapped.getClassName(),
                                "valueOf",
                                "(" + sourceType.getType() + ")" + wrapped.getType(),
                                false);
                        visitor.visitTypeInsn(Opcodes.CHECKCAST, targetType.getClassName());
                    }
                }
            }
            case BOXED_PRIMITIVE -> {
                switch (targetKind) {
                    case PRIMITIVE -> visitor.visitMethodInsn(
                            Opcodes.INVOKEVIRTUAL,
                            sourceType.getClassName(),
                            unboxMethodName(targetType.getPrimitiveType()),
                            "()" + targetType.getType(),
                            false);
                    case BOXED_PRIMITIVE -> {}
                    case OTHER -> visitor.visitTypeInsn(Opcodes.CHECKCAST, targetType.getClassName());
                }
            }
            case OTHER -> {
                switch (targetKind) {
                    case PRIMITIVE -> {
                        Class<?> targetPrimitive = targetType.getPrimitiveType();
                        ParameterizedType wrapped = type(wrap(targetPrimitive));
                        visitor.visitTypeInsn(Opcodes.CHECKCAST, wrapped.getClassName());
                        visitor.visitMethodInsn(
                                Opcodes.INVOKEVIRTUAL,
                                wrapped.getClassName(),
                                unboxMethodName(targetPrimitive),
                                "()" + targetType.getType(),
                                false);
                    }
                    case BOXED_PRIMITIVE, OTHER -> visitor.visitTypeInsn(Opcodes.CHECKCAST, targetType.getClassName());
                }
            }
        }
    }

    @Override
    public BytecodeNode getBytecode(MethodGenerationContext generationContext)
    {
        return emitAsBytecodeNode();
    }

    private static String unboxMethodName(Class<?> primitiveType)
    {
        return switch (primitiveType.getName()) {
            case "boolean" -> "booleanValue";
            case "byte" -> "byteValue";
            case "char" -> "charValue";
            case "short" -> "shortValue";
            case "int" -> "intValue";
            case "long" -> "longValue";
            case "float" -> "floatValue";
            case "double" -> "doubleValue";
            default -> throw new IllegalArgumentException("Unsupported primitive type: " + primitiveType);
        };
    }

    private static void validatePrimitiveCast(Class<?> sourceType, Class<?> targetType)
    {
        if (sourceType == void.class || targetType == void.class) {
            throw invalidCast(sourceType, targetType);
        }
        if (sourceType == boolean.class && targetType != boolean.class) {
            throw invalidCast(sourceType, targetType);
        }
        if (targetType == boolean.class && sourceType != boolean.class && sourceType != int.class) {
            throw invalidCast(sourceType, targetType);
        }
    }

    private static int firstPrimitiveCastOpcode(Class<?> sourceType, Class<?> targetType)
    {
        if (sourceType == targetType || targetType == boolean.class) {
            return NO_OPCODE;
        }
        if (sourceType == long.class) {
            return targetType == float.class ? Opcodes.L2F : (targetType == double.class ? Opcodes.L2D : Opcodes.L2I);
        }
        if (sourceType == float.class) {
            return targetType == long.class ? Opcodes.F2L : (targetType == double.class ? Opcodes.F2D : Opcodes.F2I);
        }
        if (sourceType == double.class) {
            return targetType == long.class ? Opcodes.D2L : (targetType == float.class ? Opcodes.D2F : Opcodes.D2I);
        }
        // Source is byte, char, short, or int
        if (targetType == long.class) {
            return Opcodes.I2L;
        }
        if (targetType == float.class) {
            return Opcodes.I2F;
        }
        if (targetType == double.class) {
            return Opcodes.I2D;
        }
        if (targetType == byte.class) {
            return Opcodes.I2B;
        }
        // Preserve previous behavior where byte -> char and char -> short are no-ops
        if (targetType == char.class && sourceType != byte.class) {
            return Opcodes.I2C;
        }
        if (targetType == short.class && sourceType == int.class) {
            return Opcodes.I2S;
        }
        return NO_OPCODE;
    }

    private static int secondPrimitiveCastOpcode(Class<?> sourceType, Class<?> targetType)
    {
        if (sourceType != long.class && sourceType != float.class && sourceType != double.class) {
            return NO_OPCODE;
        }
        if (targetType == byte.class) {
            return Opcodes.I2B;
        }
        if (targetType == char.class) {
            return Opcodes.I2C;
        }
        if (targetType == short.class) {
            return Opcodes.I2S;
        }
        return NO_OPCODE;
    }

    private static IllegalArgumentException invalidCast(Class<?> sourceType, Class<?> targetType)
    {
        return new IllegalArgumentException("Type %s can not be cast to %s".formatted(sourceType.getName(), targetType.getName()));
    }

    private static TypeKind getTypeKind(ParameterizedType type)
    {
        if (type.isPrimitive()) {
            return TypeKind.PRIMITIVE;
        }
        if (unwrapPrimitiveType(type) != null) {
            return TypeKind.BOXED_PRIMITIVE;
        }
        return TypeKind.OTHER;
    }

    private static Class<?> unwrapPrimitiveType(ParameterizedType boxedPrimitiveType)
    {
        return switch (boxedPrimitiveType.getClassName()) {
            case "java/lang/Boolean" -> boolean.class;
            case "java/lang/Byte" -> byte.class;
            case "java/lang/Character" -> char.class;
            case "java/lang/Short" -> short.class;
            case "java/lang/Integer" -> int.class;
            case "java/lang/Long" -> long.class;
            case "java/lang/Float" -> float.class;
            case "java/lang/Double" -> double.class;
            default -> null;
        };
    }

    @Override
    protected String formatOneLine()
    {
        return "((" + getType().getSimpleName() + ") " + instance + ")";
    }

    @Override
    public List<BytecodeNode> getChildNodes()
    {
        return ImmutableList.of(instance);
    }

    private enum TypeKind
    {
        PRIMITIVE, BOXED_PRIMITIVE, OTHER
    }
}

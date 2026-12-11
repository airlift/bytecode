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
package io.airlift.bytecode.instruction;

import com.google.common.collect.ImmutableList;
import com.google.common.primitives.Primitives;
import io.airlift.bytecode.BytecodeNode;
import io.airlift.bytecode.BytecodeVisitor;
import io.airlift.bytecode.MethodGenerationContext;
import io.airlift.bytecode.ParameterizedType;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.reflect.Method;
import java.util.List;

import static com.google.common.base.MoreObjects.toStringHelper;
import static io.airlift.bytecode.MethodDefinition.methodDescription;
import static io.airlift.bytecode.ParameterizedType.type;
import static java.util.Objects.requireNonNull;

public abstract class Constant
        implements InstructionNode
{
    private static final int INT_CACHE_MIN = -1;
    private static final int INT_CACHE_MAX = 127;
    private static final int LONG_CACHE_MIN = -1;
    private static final int LONG_CACHE_MAX = 16;

    // Lazy holder avoids static-initialization deadlock between Constant and its public subclasses
    private static final class Cache
    {
        private static final IntConstant[] INT_CACHE = new IntConstant[INT_CACHE_MAX - INT_CACHE_MIN + 1];
        private static final LongConstant[] LONG_CACHE = new LongConstant[LONG_CACHE_MAX - LONG_CACHE_MIN + 1];
        private static final NullConstant NULL_CONSTANT = new NullConstant();
        private static final BooleanConstant TRUE_CONSTANT = new BooleanConstant(true);
        private static final BooleanConstant FALSE_CONSTANT = new BooleanConstant(false);
        private static final BoxedBooleanConstant BOXED_TRUE_CONSTANT = new BoxedBooleanConstant(true);
        private static final BoxedBooleanConstant BOXED_FALSE_CONSTANT = new BoxedBooleanConstant(false);
        private static final FloatConstant FLOAT_ZERO = new FloatConstant(0.0f);
        private static final FloatConstant FLOAT_ONE = new FloatConstant(1.0f);
        private static final FloatConstant FLOAT_TWO = new FloatConstant(2.0f);
        private static final DoubleConstant DOUBLE_ZERO = new DoubleConstant(0.0d);
        private static final DoubleConstant DOUBLE_ONE = new DoubleConstant(1.0d);

        static {
            for (int i = INT_CACHE_MIN; i <= INT_CACHE_MAX; i++) {
                INT_CACHE[i - INT_CACHE_MIN] = new IntConstant(i);
            }
            for (int i = LONG_CACHE_MIN; i <= LONG_CACHE_MAX; i++) {
                LONG_CACHE[i - LONG_CACHE_MIN] = new LongConstant(i);
            }
        }
    }

    public static Constant loadNull()
    {
        return Cache.NULL_CONSTANT;
    }

    public static Constant loadBoolean(boolean value)
    {
        return value ? Cache.TRUE_CONSTANT : Cache.FALSE_CONSTANT;
    }

    public static Constant loadBoxedBoolean(boolean value)
    {
        return value ? Cache.BOXED_TRUE_CONSTANT : Cache.BOXED_FALSE_CONSTANT;
    }

    public static Constant loadInt(int value)
    {
        if (value >= INT_CACHE_MIN && value <= INT_CACHE_MAX) {
            return Cache.INT_CACHE[value - INT_CACHE_MIN];
        }
        return new IntConstant(value);
    }

    public static Constant loadBoxedInt(int value)
    {
        return new BoxedIntegerConstant(value);
    }

    public static Constant loadFloat(float value)
    {
        // Compare raw bits so -0.0f is not collapsed into +0.0f
        if (Float.floatToRawIntBits(value) == 0) {
            return Cache.FLOAT_ZERO;
        }
        if (value == 1.0f) {
            return Cache.FLOAT_ONE;
        }
        if (value == 2.0f) {
            return Cache.FLOAT_TWO;
        }
        return new FloatConstant(value);
    }

    public static Constant loadBoxedFloat(float value)
    {
        return new BoxedFloatConstant(value);
    }

    public static Constant loadLong(long value)
    {
        if (value >= LONG_CACHE_MIN && value <= LONG_CACHE_MAX) {
            return Cache.LONG_CACHE[(int) value - LONG_CACHE_MIN];
        }
        return new LongConstant(value);
    }

    public static Constant loadBoxedLong(long value)
    {
        return new BoxedLongConstant(value);
    }

    public static Constant loadDouble(double value)
    {
        // Compare raw bits so -0.0d is not collapsed into +0.0d
        if (Double.doubleToRawLongBits(value) == 0L) {
            return Cache.DOUBLE_ZERO;
        }
        if (value == 1.0d) {
            return Cache.DOUBLE_ONE;
        }
        return new DoubleConstant(value);
    }

    public static Constant loadBoxedDouble(double value)
    {
        return new BoxedDoubleConstant(value);
    }

    public static Constant loadNumber(Number value)
    {
        requireNonNull(value, "value is null");
        return switch (value) {
            case Byte byteValue -> loadInt(byteValue.intValue());
            case Short shortValue -> loadInt(shortValue.intValue());
            case Integer integerValue -> loadInt(integerValue);
            case Long longValue -> loadLong(longValue);
            case Float floatValue -> loadFloat(floatValue);
            case Double doubleValue -> loadDouble(doubleValue);
            default -> throw new IllegalStateException("Unsupported number type " + value.getClass().getSimpleName());
        };
    }

    public static Constant loadString(String value)
    {
        requireNonNull(value, "value is null");
        return new StringConstant(value);
    }

    public static Constant loadClass(Class<?> value)
    {
        requireNonNull(value, "value is null");
        return new ClassConstant(type(value));
    }

    public static Constant loadClass(ParameterizedType value)
    {
        requireNonNull(value, "value is null");
        return new ClassConstant(value);
    }

    public static Constant loadDynamic(
            String name,
            ParameterizedType type,
            Method bootstrapMethod,
            Iterable<Object> bootstrapArguments)
    {
        return new DynamicConstant(
                name,
                type,
                bootstrapMethod,
                ImmutableList.copyOf(bootstrapArguments));
    }

    public static Constant loadDynamic(
            String name,
            ParameterizedType type,
            Method bootstrapMethod,
            Object... bootstrapArguments)
    {
        return new DynamicConstant(
                name,
                type,
                bootstrapMethod,
                ImmutableList.copyOf(bootstrapArguments));
    }

    public static void emitInt(MethodVisitor visitor, int value)
    {
        if (value >= -1 && value <= 5) {
            // ICONST_M1..ICONST_5 (2..8) are consecutive opcodes centered at ICONST_0 (3)
            visitor.visitInsn(Opcodes.ICONST_0 + value);
        }
        else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            visitor.visitIntInsn(Opcodes.BIPUSH, value);
        }
        else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            visitor.visitIntInsn(Opcodes.SIPUSH, value);
        }
        else {
            visitor.visitLdcInsn(value);
        }
    }

    @SuppressWarnings("FloatingPointEquality")
    private static void emitFloat(MethodVisitor visitor, float value)
    {
        // We can not use "value == 0.0" because when value is "-0.0" the expression
        // will evaluate to true and we would convert "-0.0" to "0.0" which is
        // not the same value
        if (Float.floatToRawIntBits(value) == 0) {
            visitor.visitInsn(Opcodes.FCONST_0);
        }
        else if (value == 1.0f) {
            visitor.visitInsn(Opcodes.FCONST_1);
        }
        else if (value == 2.0f) {
            visitor.visitInsn(Opcodes.FCONST_2);
        }
        else {
            visitor.visitLdcInsn(value);
        }
    }

    private static void emitLong(MethodVisitor visitor, long value)
    {
        if (value == 0) {
            visitor.visitInsn(Opcodes.LCONST_0);
        }
        else if (value == 1) {
            visitor.visitInsn(Opcodes.LCONST_1);
        }
        else {
            visitor.visitLdcInsn(value);
        }
    }

    @SuppressWarnings("FloatingPointEquality")
    private static void emitDouble(MethodVisitor visitor, double value)
    {
        // We can not use "value == 0.0" because when value is "-0.0" the expression
        // will evaluate to true and we would convert "-0.0" to "0.0" which is
        // not the same value
        if (Double.doubleToRawLongBits(value) == 0L) {
            visitor.visitInsn(Opcodes.DCONST_0);
        }
        else if (value == 1.0) {
            visitor.visitInsn(Opcodes.DCONST_1);
        }
        else {
            visitor.visitLdcInsn(value);
        }
    }

    public abstract Object getValue();

    @Override
    public List<BytecodeNode> getChildNodes()
    {
        return ImmutableList.of();
    }

    @Override
    public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
    {
        return visitor.visitConstant(parent, this);
    }

    @Override
    public String toString()
    {
        return toStringHelper(this)
                .add("value", getValue())
                .toString();
    }

    public static class NullConstant
            extends Constant
    {
        @Override
        public Object getValue()
        {
            return null;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            visitor.visitInsn(Opcodes.ACONST_NULL);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitConstant(parent, this);
        }
    }

    public static class BooleanConstant
            extends Constant
    {
        private final boolean value;

        private BooleanConstant(boolean value)
        {
            this.value = value;
        }

        @Override
        public Boolean getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            visitor.visitInsn(value ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitBooleanConstant(parent, this);
        }
    }

    public static class BoxedBooleanConstant
            extends Constant
    {
        private final boolean value;

        private BoxedBooleanConstant(boolean value)
        {
            this.value = value;
        }

        @Override
        public Boolean getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            visitor.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/Boolean", value ? "TRUE" : "FALSE", "Ljava/lang/Boolean;");
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitBoxedBooleanConstant(parent, this);
        }
    }

    public static class IntConstant
            extends Constant
    {
        private final int value;

        private IntConstant(int value)
        {
            this.value = value;
        }

        @Override
        public Integer getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitInt(visitor, value);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitIntConstant(parent, this);
        }
    }

    public static class BoxedIntegerConstant
            extends Constant
    {
        private final int value;

        private BoxedIntegerConstant(int value)
        {
            this.value = value;
        }

        @Override
        public Integer getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitInt(visitor, value);
            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitBoxedIntegerConstant(parent, this);
        }
    }

    public static class FloatConstant
            extends Constant
    {
        private final float value;

        private FloatConstant(float value)
        {
            this.value = value;
        }

        @Override
        public Float getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitFloat(visitor, value);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitFloatConstant(parent, this);
        }
    }

    public static class BoxedFloatConstant
            extends Constant
    {
        private final float value;

        private BoxedFloatConstant(float value)
        {
            this.value = value;
        }

        @Override
        public Float getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitFloat(visitor, value);
            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float", "valueOf", "(F)Ljava/lang/Float;", false);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitBoxedFloatConstant(parent, this);
        }
    }

    public static class LongConstant
            extends Constant
    {
        private final long value;

        private LongConstant(long value)
        {
            this.value = value;
        }

        @Override
        public Long getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitLong(visitor, value);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitLongConstant(parent, this);
        }
    }

    public static class BoxedLongConstant
            extends Constant
    {
        private final long value;

        private BoxedLongConstant(long value)
        {
            this.value = value;
        }

        @Override
        public Long getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitLong(visitor, value);
            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitBoxedLongConstant(parent, this);
        }
    }

    public static class DoubleConstant
            extends Constant
    {
        private final double value;

        private DoubleConstant(double value)
        {
            this.value = value;
        }

        @Override
        public Double getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitDouble(visitor, value);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitDoubleConstant(parent, this);
        }
    }

    public static class BoxedDoubleConstant
            extends Constant
    {
        private final double value;

        private BoxedDoubleConstant(double value)
        {
            this.value = value;
        }

        @Override
        public Double getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            emitDouble(visitor, value);
            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf", "(D)Ljava/lang/Double;", false);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitBoxedDoubleConstant(parent, this);
        }
    }

    public static class StringConstant
            extends Constant
    {
        private final String value;

        private StringConstant(String value)
        {
            this.value = value;
        }

        @Override
        public String getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            visitor.visitLdcInsn(value);
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitStringConstant(parent, this);
        }
    }

    public static class ClassConstant
            extends Constant
    {
        private final ParameterizedType value;

        private ClassConstant(ParameterizedType value)
        {
            this.value = value;
        }

        @Override
        public ParameterizedType getValue()
        {
            return value;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            if (value.isPrimitive()) {
                Class<?> wrapper = Primitives.wrap(value.getPrimitiveType());
                visitor.visitFieldInsn(Opcodes.GETSTATIC, type(wrapper).getClassName(), "TYPE", "Ljava/lang/Class;");
            }
            else {
                visitor.visitLdcInsn(Type.getType(value.getType()));
            }
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitClassConstant(parent, this);
        }
    }

    public static class DynamicConstant
            extends Constant
    {
        private final String name;
        private final ParameterizedType type;
        private final Method bootstrapMethod;
        private final List<Object> bootstrapArguments;

        public DynamicConstant(String name, ParameterizedType type, Method bootstrapMethod, List<Object> bootstrapArguments)
        {
            this.name = name;
            this.type = type;
            this.bootstrapMethod = bootstrapMethod;
            this.bootstrapArguments = bootstrapArguments;
        }

        @Override
        public ParameterizedType getValue()
        {
            return type;
        }

        public String getName()
        {
            return name;
        }

        public Method getBootstrapMethod()
        {
            return bootstrapMethod;
        }

        public List<Object> getBootstrapArguments()
        {
            return bootstrapArguments;
        }

        @Override
        public void accept(MethodVisitor visitor, MethodGenerationContext generationContext)
        {
            Handle bootstrapMethodHandle = new Handle(
                    Opcodes.H_INVOKESTATIC,
                    type(bootstrapMethod.getDeclaringClass()).getClassName(),
                    bootstrapMethod.getName(),
                    methodDescription(
                            bootstrapMethod.getReturnType(),
                            bootstrapMethod.getParameterTypes()),
                    false);

            visitor.visitLdcInsn(new ConstantDynamic(
                    name,
                    type.getType(),
                    bootstrapMethodHandle,
                    bootstrapArguments.toArray()));
        }

        @Override
        public <T> T accept(BytecodeNode parent, BytecodeVisitor<T> visitor)
        {
            return visitor.visitDynamicConstant(parent, this);
        }
    }
}

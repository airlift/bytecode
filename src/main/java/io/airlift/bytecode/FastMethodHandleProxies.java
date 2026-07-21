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
import io.airlift.bytecode.control.TryCatch;
import io.airlift.bytecode.control.TryCatch.CatchBlock;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleProxies;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Throwables.throwIfUnchecked;
import static com.google.common.collect.MoreCollectors.onlyElement;
import static io.airlift.bytecode.Access.FINAL;
import static io.airlift.bytecode.Access.PUBLIC;
import static io.airlift.bytecode.Access.SYNTHETIC;
import static io.airlift.bytecode.Access.a;
import static io.airlift.bytecode.HiddenClassGenerator.hiddenClassGenerator;
import static io.airlift.bytecode.Parameter.arg;
import static io.airlift.bytecode.ParameterizedType.type;
import static io.airlift.bytecode.ParameterizedType.typeFromJavaClassName;
import static java.lang.invoke.MethodHandles.lookup;
import static java.lang.invoke.MethodType.methodType;
import static java.util.Arrays.stream;
import static java.util.Objects.requireNonNull;

public final class FastMethodHandleProxies
{
    private FastMethodHandleProxies() {}

    /**
     * Faster version of {@link MethodHandleProxies#asInterfaceInstance(Class, MethodHandle)}.
     * <p>
     * {@code type} must be visible from this library's class loader; otherwise use
     * {@link #asInterfaceInstance(Lookup, String, Class, MethodHandle)} with a lookup that
     * can see the interface.
     *
     * @param <T> the desired type of the wrapper, a single-method interface
     * @param type a class object representing {@code T}
     * @param target the method handle to invoke from the wrapper
     * @return a correctly-typed wrapper for the given target
     */
    public static <T> T asInterfaceInstance(Class<T> type, MethodHandle target)
    {
        requireNonNull(type, "type is null");
        return asInterfaceInstance(type.getName(), type, target);
    }

    /**
     * Faster version of {@link MethodHandleProxies#asInterfaceInstance(Class, MethodHandle)}.
     * <p>
     * {@code type} must be visible from this library's class loader; otherwise use
     * {@link #asInterfaceInstance(Lookup, String, Class, MethodHandle)} with a lookup that
     * can see the interface.
     *
     * @param <T> the desired type of the wrapper, a single-method interface
     * @param className stem for the generated hidden class name; dots and slashes become {@code $},
     *         the class is placed in this library's package, and the JVM appends a unique suffix
     * @param type a class object representing {@code T}
     * @param target the method handle to invoke from the wrapper
     * @return a correctly-typed wrapper for the given target
     */
    public static <T> T asInterfaceInstance(String className, Class<T> type, MethodHandle target)
    {
        return asInterfaceInstance(lookup(), className, type, target);
    }

    /**
     * Faster version of {@link MethodHandleProxies#asInterfaceInstance(Class, MethodHandle)}.
     * <p>
     * The proxy is defined as a hidden class in the runtime package of the lookup class, so
     * {@code type} must be visible from the lookup class rather than from this library.
     *
     * @param <T> the desired type of the wrapper, a single-method interface
     * @param lookup the lookup used to define the proxy class; must have full privilege access,
     *         such as a caller's own {@link MethodHandles#lookup()}
     * @param className stem for the generated hidden class name; dots and slashes become {@code $},
     *         the class is placed in the lookup class's package, and the JVM appends a unique suffix
     * @param type a class object representing {@code T}
     * @param target the method handle to invoke from the wrapper
     * @return a correctly-typed wrapper for the given target
     */
    public static <T> T asInterfaceInstance(Lookup lookup, String className, Class<T> type, MethodHandle target)
    {
        requireNonNull(lookup, "lookup is null");
        requireNonNull(className, "className is null");
        requireNonNull(type, "type is null");
        requireNonNull(target, "target is null");
        checkArgument(type.isInterface() && Modifier.isPublic(type.getModifiers()), "not a public interface: %s", type.getName());
        verifyInterfaceVisible(lookup, type);

        ClassDefinition classDefinition = new ClassDefinition(
                a(PUBLIC, FINAL, SYNTHETIC),
                typeFromJavaClassName(hiddenClassName(lookup, className)),
                type(Object.class),
                type(type));

        classDefinition.declareDefaultConstructor(a(PUBLIC));

        Method method = getSingleAbstractMethod(type);
        Class<?>[] parameterTypes = method.getParameterTypes();
        MethodHandle adaptedTarget = target.asType(methodType(method.getReturnType(), parameterTypes));

        List<Parameter> parameters = new ArrayList<>();
        for (int i = 0; i < parameterTypes.length; i++) {
            parameters.add(arg("arg" + i, parameterTypes[i]));
        }

        MethodDefinition methodDefinition = classDefinition.declareMethod(
                a(PUBLIC),
                method.getName(),
                type(method.getReturnType()),
                parameters);

        // unchecked throwables and exceptions declared by the interface method propagate
        // as-is; anything else is wrapped, matching MethodHandleProxies
        ImmutableList.Builder<ParameterizedType> exceptionTypes = ImmutableList.builder();
        exceptionTypes.add(type(RuntimeException.class), type(Error.class));
        for (Class<?> exceptionType : method.getExceptionTypes()) {
            methodDefinition.addException(exceptionType.asSubclass(Throwable.class));
            exceptionTypes.add(type(exceptionType));
        }

        BytecodeNode throwUndeclared = new BytecodeBlock()
                .newObject(UndeclaredThrowableException.class)
                .append(OpCode.DUP_X1)
                .swap()
                .invokeConstructor(UndeclaredThrowableException.class, Throwable.class)
                .throwObject();

        ClassDataBinder binder = new ClassDataBinder();
        BytecodeNode invocation = binder.bindHandle(adaptedTarget)
                .invoke(ImmutableList.copyOf(parameters))
                .ret();

        methodDefinition.getBody().append(new TryCatch(invocation, ImmutableList.of(
                new CatchBlock(new BytecodeBlock().throwObject(), exceptionTypes.build()),
                new CatchBlock(throwUndeclared, ImmutableList.of()))));

        Class<? extends T> newClass = hiddenClassGenerator(lookup)
                .defineHiddenClass(classDefinition, type, binder);
        try {
            return type.cast(lookup.findConstructor(newClass, methodType(void.class)).invoke());
        }
        catch (Throwable e) {
            throwIfUnchecked(e);
            throw new RuntimeException(e);
        }
    }

    private static void verifyInterfaceVisible(Lookup lookup, Class<?> type)
    {
        Class<?> resolved;
        try {
            resolved = lookup.findClass(type.getName());
        }
        catch (ClassNotFoundException | IllegalAccessException e) {
            throw new IllegalArgumentException(
                    "Interface %s is not visible from lookup %s; pass a lookup that can see the interface".formatted(type.getName(), lookup),
                    e);
        }
        checkArgument(
                resolved == type,
                "Interface %s resolves to a different class from lookup %s; pass a lookup that can see the interface",
                type.getName(),
                lookup);
    }

    /**
     * The requested name is flattened into a stem in the lookup class's package;
     * the JVM appends a unique suffix, so no counter is needed.
     */
    private static String hiddenClassName(Lookup lookup, String className)
    {
        String stem = className.replace('.', '$').replace('/', '$');
        String packageName = lookup.lookupClass().getPackageName();
        return packageName.isEmpty() ? stem : packageName + "." + stem;
    }

    private static <T> Method getSingleAbstractMethod(Class<T> type)
    {
        return stream(type.getMethods())
                .filter(method -> Modifier.isAbstract(method.getModifiers()))
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .filter(method -> method.getDeclaringClass() != Object.class)
                .filter(FastMethodHandleProxies::notJavaObjectMethod)
                .collect(onlyElement());
    }

    private static boolean notJavaObjectMethod(Method method)
    {
        return notMethodMatches(method, "toString", String.class) &&
                notMethodMatches(method, "hashCode", int.class) &&
                notMethodMatches(method, "equals", boolean.class, Object.class);
    }

    private static boolean notMethodMatches(Method method, String name, Class<?> returnType, Class<?>... parameterTypes)
    {
        return method.getParameterCount() != parameterTypes.length ||
                method.getReturnType() != returnType ||
                !name.equals(method.getName()) ||
                !Arrays.equals(method.getParameterTypes(), parameterTypes);
    }
}

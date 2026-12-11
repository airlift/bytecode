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
import io.airlift.bytecode.expression.BytecodeExpression;
import jakarta.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static io.airlift.bytecode.ParameterizedType.type;
import static java.util.Objects.requireNonNull;

public class Scope
{
    @Nullable
    private Map<String, Variable> variables;
    @Nullable
    private Map<String, Variable> tempVariables;
    private final List<Variable> allVariables = new ArrayList<>();
    @Nullable
    private Map<ParameterizedType, Deque<Variable>> releasedTempVariables;

    private final Variable thisVariable;

    private int nextTempVariableId;

    // This can only be constructed by a method definition
    Scope(Optional<ParameterizedType> thisType, Iterable<Parameter> parameters)
    {
        if (thisType.isPresent()) {
            thisVariable = new Variable("this", thisType.orElseThrow());
            allVariables.add(thisVariable);
            getOrCreateVariables().put("this", thisVariable);
        }
        else {
            thisVariable = null;
        }

        for (Parameter parameter : parameters) {
            getOrCreateVariables().put(parameter.getName(), parameter);
            allVariables.add(parameter);
        }
    }

    private Map<String, Variable> getOrCreateVariables()
    {
        if (variables == null) {
            variables = new HashMap<>(8);
        }
        return variables;
    }

    public List<Variable> getVariables()
    {
        return ImmutableList.copyOf(allVariables);
    }

    // returns the live list; callers must not mutate it
    List<Variable> getLiveVariables()
    {
        return allVariables;
    }

    public Variable createTempVariable(Class<?> type)
    {
        ParameterizedType parameterizedType = type(type);
        // reserve a slot for this variable
        Variable variable = new Variable("temp_" + nextTempVariableId, parameterizedType);
        nextTempVariableId += parameterizedType.getSlotSize();

        if (tempVariables == null) {
            tempVariables = new HashMap<>(4);
        }
        tempVariables.put(variable.getName(), variable);
        allVariables.add(variable);

        return variable;
    }

    public Variable getOrCreateTempVariable(Class<?> type)
    {
        if (releasedTempVariables != null) {
            Deque<Variable> typeVariables = releasedTempVariables.get(type(type));
            if (typeVariables != null && !typeVariables.isEmpty()) {
                return typeVariables.pop();
            }
        }
        return createTempVariable(type);
    }

    public void releaseTempVariableForReuse(Variable tempVariable)
    {
        requireNonNull(tempVariable, "tempVariable is null");
        checkArgument(tempVariables != null && tempVariable == tempVariables.get(tempVariable.getName()), "invalid tempVariable release: %s", tempVariable);
        if (releasedTempVariables == null) {
            releasedTempVariables = new HashMap<>(4);
        }
        releasedTempVariables.computeIfAbsent(tempVariable.getType(), _ -> new ArrayDeque<>(4)).push(tempVariable);
    }

    public Variable getTempVariable(String name)
    {
        Variable variable = tempVariables == null ? null : tempVariables.get(name);
        checkArgument(variable != null, "Temp variable '%s' not defined", name);
        return variable;
    }

    public Variable getThis()
    {
        checkState(thisVariable != null, "Static methods do not have a 'this' variable");
        return thisVariable;
    }

    public Variable getVariable(String name)
    {
        Variable variable = variables == null ? null : variables.get(name);
        checkArgument(variable != null, "Variable '%s' not defined", name);
        return variable;
    }

    public Variable declareVariable(Class<?> type, String variableName)
    {
        return declareVariable(type(type), variableName);
    }

    public Variable declareVariable(ParameterizedType type, String variableName)
    {
        requireNonNull(type, "type is null");
        requireNonNull(variableName, "variableName is null");
        Map<String, Variable> map = getOrCreateVariables();
        checkArgument(!map.containsKey(variableName), "There is already a variable named %s", variableName);
        checkArgument(!variableName.equals("this"), "The 'this' variable can not be declared");

        Variable variable = new Variable(variableName, type);

        map.put(variableName, variable);
        allVariables.add(variable);

        return variable;
    }

    public Variable declareVariable(String variableName, BytecodeBlock block, BytecodeExpression initialValue)
    {
        Variable variable = declareVariable(initialValue.getType(), variableName);
        block.append(variable.set(initialValue));
        return variable;
    }
}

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

import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

public class MethodGenerationContext
{
    private final MethodVisitor methodVisitor;

    private final Set<Scope> allEnteredScopes = new HashSet<>(4);
    private final Deque<ScopeContext> scopes = new ArrayDeque<>(2);

    private final Map<Variable, Integer> variableSlots = new IdentityHashMap<>(8);
    private int nextSlot;

    private int currentLineNumber = -1;

    public MethodGenerationContext(MethodVisitor methodVisitor)
    {
        this.methodVisitor = requireNonNull(methodVisitor, "methodVisitor is null");
    }

    public void enterScope(Scope scope)
    {
        requireNonNull(scope, "scope is null");

        checkArgument(allEnteredScopes.add(scope), "scope has already been entered");

        List<Variable> variables = List.copyOf(scope.getLiveVariables());
        ScopeContext scopeContext = new ScopeContext(scope, variables);
        scopes.addLast(scopeContext);

        for (Variable variable : variables) {
            checkArgument(!"this".equals(variable.getName()) || nextSlot == 0, "The 'this' variable must be in slot 0");
            variableSlots.put(variable, nextSlot);
            nextSlot += variable.getType().getSlotSize();
        }

        methodVisitor.visitLabel(scopeContext.startLabel);
    }

    public void exitScope(Scope scope)
    {
        checkArgument(allEnteredScopes.contains(scope), "scope has not been entered");
        checkArgument(!scopes.isEmpty() && scope == scopes.peekLast().scope, "Scope is not top of the stack");

        ScopeContext scopeContext = scopes.removeLast();

        methodVisitor.visitLabel(scopeContext.endLabel);

        for (Variable variable : scopeContext.variables) {
            ParameterizedType variableType = variable.getType();
            methodVisitor.visitLocalVariable(
                    variable.getName(),
                    variableType.getType(),
                    variableType.getGenericSignature(),
                    scopeContext.startLabel,
                    scopeContext.endLabel,
                    getVariableSlot(variable));
        }

        // removeAll on the key set would scan the variable list for every mapping
        for (Variable variable : scopeContext.variables) {
            variableSlots.remove(variable);
        }
    }

    public int getVariableSlot(Variable variable)
    {
        Integer slot = variableSlots.get(variable);
        checkArgument(slot != null, "Variable '%s' has not been assigned a slot", variable);
        return slot;
    }

    public boolean updateLineNumber(int lineNumber)
    {
        if (lineNumber == currentLineNumber) {
            return false;
        }

        currentLineNumber = lineNumber;
        return true;
    }

    private static final class ScopeContext
    {
        private final Scope scope;
        private final List<Variable> variables;
        private final Label startLabel = new Label();
        private final Label endLabel = new Label();

        public ScopeContext(Scope scope, List<Variable> variables)
        {
            this.scope = scope;
            this.variables = variables;
        }
    }
}

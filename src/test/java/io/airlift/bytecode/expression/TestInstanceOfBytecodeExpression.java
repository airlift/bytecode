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

import org.junit.jupiter.api.Test;

import static io.airlift.bytecode.expression.BytecodeExpressionAssertions.assertBytecodeExpression;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantNull;
import static io.airlift.bytecode.expression.BytecodeExpressions.constantString;

class TestInstanceOfBytecodeExpression
{
    @Test
    void testInstanceOf()
            throws Exception
    {
        assertBytecodeExpression(
                constantString("foo").instanceOf(String.class),
                true,
                "\"foo\" instanceof class java.lang.String");
        assertBytecodeExpression(
                constantString("foo").instanceOf(CharSequence.class),
                true,
                "\"foo\" instanceof interface java.lang.CharSequence");
        assertBytecodeExpression(
                constantString("foo").instanceOf(Integer.class),
                false,
                "\"foo\" instanceof class java.lang.Integer");
        assertBytecodeExpression(
                constantNull(Object.class).instanceOf(String.class),
                false,
                "null instanceof class java.lang.String");
    }
}

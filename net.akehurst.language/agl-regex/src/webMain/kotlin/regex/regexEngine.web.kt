/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.regex.agl

// JS engines report an exhausted stack as a RangeError, with a message that differs per engine
// (V8: "Maximum call stack size exceeded", SpiderMonkey: "too much recursion")
internal actual fun Throwable.isStackOverflow(): Boolean {
    val msg = this.message ?: return false
    return msg.contains("call stack size exceeded", ignoreCase = true) || msg.contains("too much recursion", ignoreCase = true)
}

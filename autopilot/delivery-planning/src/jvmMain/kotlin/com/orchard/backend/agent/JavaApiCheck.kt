package com.orchard.backend.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class JavaApiCheck(
    val path: String, val owner: String, val operation: String, val member: String,
    val parameters: List<String>, val result: String,
) {
    val packageName: String get() = owner.substringBeforeLast('.')

    fun subject(prerequisite: String) = "$prerequisite:${Json.encodeToString(this)}"

    fun validFor(paths: List<String>): Boolean {
        fun qualified(type: String) = type.length <= 200 && '.' in type &&
            javax.lang.model.SourceVersion.isName(type) && type.all { it.isLetterOrDigit() || it in "_." }
        fun type(value: String) = qualified(value) || value in setOf("boolean", "byte", "short", "int", "long", "float", "double", "char")
        return path in paths && qualified(owner) && parameters.size <= 6 && parameters.all(::type) &&
            when (operation) {
                "CONSTRUCTOR" -> member.isEmpty() && result == owner
                "STATIC", "INSTANCE" -> member.length in 1..100 && '.' !in member &&
                    member.all { it.isLetterOrDigit() || it == '_' } && javax.lang.model.SourceVersion.isName(member) &&
                    (result == "void" || type(result))
                else -> false
            }
    }
}

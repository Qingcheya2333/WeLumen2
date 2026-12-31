package com.example.dx.anchor

import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Method

object JvmDescriptor {

    fun typeDescriptor(clazz: Class<*>): String = when (clazz) {
        Void.TYPE -> "V"
        java.lang.Boolean.TYPE -> "Z"
        java.lang.Byte.TYPE -> "B"
        java.lang.Short.TYPE -> "S"
        Character.TYPE -> "C"
        Integer.TYPE -> "I"
        java.lang.Long.TYPE -> "J"
        java.lang.Float.TYPE -> "F"
        java.lang.Double.TYPE -> "D"
        else -> if (clazz.isArray) {
            clazz.name.replace('.', '/')
        } else {
            "L${clazz.name.replace('.', '/')};"
        }
    }

    fun executableName(executable: Executable): String =
        if (executable is Constructor<*>) "<init>" else executable.name

    fun executableDescriptor(executable: Executable): String {
        val sb = StringBuilder("(")
        for (p in executable.parameterTypes) {
            sb.append(typeDescriptor(p))
        }
        sb.append(')')
        val ret = if (executable is Method) typeDescriptor(executable.returnType) else "V"
        sb.append(ret)
        return sb.toString()
    }

    fun jvmToJavaTypeName(desc: String): String {
        val trimmed = desc.trim()
        return when (trimmed) {
            "V", "void" -> "void"
            "Z", "boolean" -> "boolean"
            "B", "byte" -> "byte"
            "S", "short" -> "short"
            "C", "char" -> "char"
            "I", "int" -> "int"
            "J", "long" -> "long"
            "F", "float" -> "float"
            "D", "double" -> "double"
            "*" -> "*"
            else -> when {
                trimmed.startsWith("[") -> {
                    val dims = trimmed.takeWhile { it == '[' }.length
                    val elem = jvmToJavaTypeName(trimmed.substring(dims))
                    elem + "[]".repeat(dims)
                }
                trimmed.startsWith("L") && trimmed.endsWith(";") -> {
                    trimmed.substring(1, trimmed.length - 1).replace('/', '.')
                }
                else -> trimmed
            }
        }
    }

    fun normalizeReturnDescriptor(ret: String): String = when (ret.trim()) {
        "void", "V" -> "V"
        "boolean", "Z" -> "Z"
        "byte", "B" -> "B"
        "short", "S" -> "S"
        "char", "C" -> "C"
        "int", "I" -> "I"
        "long", "J" -> "J"
        "float", "F" -> "F"
        "double", "D" -> "D"
        "*" -> "*"
        else -> {
            val r = ret.trim()
            if (r.startsWith("L") && r.endsWith(";") || r.startsWith("[")) r
            else "L${r.replace('.', '/')};"
        }
    }

    fun matchesShape(executable: Executable, shape: AnchorShape): Boolean {
        val name = executableName(executable)
        if (!shape.methodName.isNullOrBlank() && shape.methodName != name) {
            return false
        }
        val params = executable.parameterTypes
        if (params.size != shape.params) {
            return false
        }
        val retDesc = if (executable is Method) typeDescriptor(executable.returnType) else "V"
        val expectedRet = normalizeReturnDescriptor(shape.ret)
        if (expectedRet != "*" && retDesc != expectedRet) {
            return false
        }
        if (shape.paramTypes.isNotEmpty()) {
            if (shape.paramTypes.size != params.size) return false
            for (i in params.indices) {
                val expected = shape.paramTypes[i].trim()
                if (expected == "*" || expected.isEmpty()) continue
                val normalized = normalizeReturnDescriptor(expected)
                if (typeDescriptor(params[i]) != normalized) {
                    return false
                }
            }
        }
        return true
    }

    fun matchesShapeSignature(
        methodName: String,
        paramJavaTypes: List<String>,
        returnJavaType: String,
        shape: AnchorShape
    ): Boolean {
        if (!shape.methodName.isNullOrBlank() && shape.methodName != methodName) {
            return false
        }
        if (paramJavaTypes.size != shape.params) {
            return false
        }
        val expectedRet = jvmToJavaTypeName(shape.ret)
        if (expectedRet != "*" && returnJavaType != expectedRet) {
            return false
        }
        if (shape.paramTypes.isNotEmpty()) {
            if (shape.paramTypes.size != paramJavaTypes.size) return false
            for (i in paramJavaTypes.indices) {
                val expected = jvmToJavaTypeName(shape.paramTypes[i])
                if (expected == "*" || expected.isEmpty()) continue
                if (paramJavaTypes[i] != expected) {
                    return false
                }
            }
        }
        return true
    }
}

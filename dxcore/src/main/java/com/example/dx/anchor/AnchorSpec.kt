package com.example.dx.anchor

import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Executable

data class AnchorShape(
    val methodName: String? = null,
    val params: Int = 0,
    val paramTypes: List<String> = emptyList(),
    val ret: String = "V",
    val strings: List<String> = emptyList()
)

data class AnchorVariant(
    val cls: String,
    val method: String,
    val desc: String
)

data class AnchorSpec(
    val id: String,
    val feature: String,
    val cls: String,
    val method: String,
    val desc: String,
    val tags: List<String> = emptyList(),
    val shapes: List<AnchorShape> = emptyList(),
    val required: Boolean = true,
    val note: String = "",
    val dexId: Int = -1,
    val variants: Map<Long, AnchorVariant> = emptyMap()
) {
    fun variantFor(versionCode: Long): AnchorVariant? = variants[versionCode]
}

data class AnchorTable(
    val schema: Int,
    val hostPkg: String,
    val hostVersionName: String,
    val hostVersionCode: Long,
    val anchors: List<AnchorSpec>
) {
    fun byFeature(featureKey: String): List<AnchorSpec> =
        anchors.filter { it.feature == featureKey }

    fun byId(id: String): AnchorSpec? =
        anchors.firstOrNull { it.id == id }
}

data class TagIndex(
    val schema: Int,
    val hostVersionCode: Long,
    val tags: Map<String, List<String>>,
    val nativeBacked: Boolean = false
) {
    fun candidatesFor(tag: String): List<String> {
        return tags[tag].orEmpty()
    }

    companion object {
        val EMPTY = TagIndex(schema = 1, hostVersionCode = 0L, tags = emptyMap())
    }
}

data class AnchorResolutionResult(
    val spec: AnchorSpec,
    val status: AnchorStatus,
    val tier: ResolutionTier,
    val executable: Executable? = null,
    val resolvedClass: String? = null,
    val resolvedMethod: String? = null,
    val resolvedDesc: String? = null,
    val reason: String = "",
    val candidates: List<String> = emptyList(),
    val elapsedMs: Long = 0L
) {
    val resolvedSignature: String?
        get() = if (resolvedClass != null && resolvedMethod != null && resolvedDesc != null) {
            "$resolvedClass#$resolvedMethod$resolvedDesc"
        } else {
            null
        }
}

object AnchorTableParser {
    fun parseTargets(jsonText: String): AnchorTable {
        val root = JSONObject(jsonText)
        val schema = root.optInt("schema", 1)
        val host = root.optJSONObject("host") ?: JSONObject()
        val hostPkg = host.optString("pkg", "com.tencent.mm")
        val hostVersionName = host.optString("versionName", "8.0.79-8.0.81")
        val hostVersionCode = host.optLong("versionCode", 3220L)

        val arr = root.optJSONArray("anchors") ?: JSONArray()
        val anchors = ArrayList<AnchorSpec>(arr.length())
        for (i in 0 until arr.length()) {
            anchors.add(parseSingleAnchor(arr.getJSONObject(i)))
        }
        return AnchorTable(
            schema = schema,
            hostPkg = hostPkg,
            hostVersionName = hostVersionName,
            hostVersionCode = hostVersionCode,
            anchors = anchors
        )
    }

    fun parseSingleAnchor(obj: JSONObject): AnchorSpec {
        val tags = obj.optJSONArray("tags").toStringList()
        val shapesArr = obj.optJSONArray("shapes") ?: JSONArray()
        val shapes = ArrayList<AnchorShape>(shapesArr.length())
        for (j in 0 until shapesArr.length()) {
            val s = shapesArr.getJSONObject(j)
            val paramTypes = when {
                s.has("paramTypes") -> s.optJSONArray("paramTypes").toStringList()
                s.has("paramType") -> listOf(s.getString("paramType"))
                else -> emptyList()
            }
            shapes.add(
                AnchorShape(
                    methodName = s.optString("methodName", "").takeIf { it.isNotBlank() },
                    params = s.optInt("params", paramTypes.size),
                    paramTypes = paramTypes,
                    ret = s.optString("ret", "V"),
                    strings = s.optJSONArray("strings").toStringList()
                )
            )
        }
        val variantsObj = obj.optJSONObject("variants")
        val variants = if (variantsObj != null) {
            val map = LinkedHashMap<Long, AnchorVariant>(variantsObj.length())
            val vk = variantsObj.keys()
            while (vk.hasNext()) {
                val verStr = vk.next()
                val vc = verStr.toLongOrNull() ?: continue
                val vo = variantsObj.optJSONObject(verStr) ?: continue
                val vCls = vo.optString("cls")
                val vMethod = vo.optString("method")
                val vDesc = vo.optString("desc")
                if (vCls.isNotBlank() && vMethod.isNotBlank() && vDesc.isNotBlank()) {
                    map[vc] = AnchorVariant(vCls, vMethod, vDesc)
                }
            }
            map
        } else {
            emptyMap()
        }
        return AnchorSpec(
            id = obj.getString("id"),
            feature = obj.optString("feature", obj.getString("id").substringBefore(".")),
            cls = obj.getString("cls"),
            method = obj.getString("method"),
            desc = obj.getString("desc"),
            tags = tags,
            shapes = shapes,
            required = obj.optBoolean("required", true),
            note = obj.optString("note", ""),
            dexId = obj.optInt("dexId", -1),
            variants = variants
        )
    }

    fun parseTagIndex(jsonText: String): TagIndex {
        val root = JSONObject(jsonText)
        val schema = root.optInt("schema", 1)
        val hostVersionCode = root.optLong("hostVersionCode", 3220L)
        val tagsObj = root.optJSONObject("tags") ?: JSONObject()
        val map = LinkedHashMap<String, List<String>>()
        val keys = tagsObj.keys()
        while (keys.hasNext()) {
            val tag = keys.next()
            map[tag] = tagsObj.optJSONArray(tag).toStringList()
        }
        return TagIndex(schema = schema, hostVersionCode = hostVersionCode, tags = map)
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            val v = optString(i, "")
            if (v.isNotEmpty()) out.add(v)
        }
        return out
    }
}

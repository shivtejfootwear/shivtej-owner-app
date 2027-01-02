package com.shivtej.owner.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A material the owner added with "+ Add custom" in Add Item (update 51).
 * Kept on this phone (as JSON) and on the server (table owner_custom_materials), so every phone gets it.
 */
data class CustomMaterial(val id: String, val name: String, val updatedMs: Long = 0L)

object CustomMaterials {
    fun parse(json: String): List<CustomMaterial> = try {
        val a = JSONArray(json.ifBlank { "[]" })
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            if (name.isEmpty()) null
            else CustomMaterial(o.optString("id").ifBlank { UUID.randomUUID().toString() }, name, o.optLong("updated", 0L))
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun toJson(list: List<CustomMaterial>): String {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("updated", it.updatedMs)) }
        return a.toString()
    }

    /** The same name in any letter case is one material. */
    fun sameName(a: String, b: String): Boolean = a.trim().equals(b.trim(), ignoreCase = true)
}

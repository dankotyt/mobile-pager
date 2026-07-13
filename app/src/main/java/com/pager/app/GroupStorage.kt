// GroupStorage.kt
package com.pager.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Группы — это только способ ОТОБРАЖЕНИЯ списка дежурных для конкретного диспетчера,
 * поэтому хранятся локально на его телефоне (SharedPreferences), а не на сервере.
 * Другой диспетчер, вошедший на другом телефоне, увидит свои собственные группы (пустые,
 * пока не создаст их сам) — это ожидаемое поведение, а не баг.
 */
object GroupStorage {
    private const val PREFS = "duty_groups"
    private const val KEY = "groups_json"

    fun loadGroups(context: Context): MutableList<Group> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = prefs.getString(KEY, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(json)
            val result = mutableListOf<Group>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val members = mutableListOf<String>()
                val memArr = obj.optJSONArray("memberIds")
                if (memArr != null) {
                    for (j in 0 until memArr.length()) members.add(memArr.getString(j))
                }
                result.add(Group(obj.getString("id"), obj.getString("name"), members))
            }
            result
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun saveGroups(context: Context, groups: List<Group>) {
        val arr = JSONArray()
        groups.forEach { g ->
            val obj = JSONObject()
            obj.put("id", g.id)
            obj.put("name", g.name)
            obj.put("memberIds", JSONArray(g.memberIds))
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString())
            .apply()
    }
}

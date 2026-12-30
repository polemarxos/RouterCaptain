package com.polemarxos.routercaptain.core

import org.json.JSONObject

/** The private key for the server. The app only puts it into the command and never saves it. */
object ServerKey {
    /** What the server program needs of it, on one line without any special character. */
    fun parse(text: String, project: String): String {
        fun wrong(p: FirebaseConfig.Problem): Nothing = throw FirebaseConfig.Wrong(p)
        val o = runCatching { JSONObject(text) }.getOrNull() ?: wrong(FirebaseConfig.Problem.NOT_KEY)
        if (o.has("project_info")) wrong(FirebaseConfig.Problem.PHONE_FILE)
        val names = listOf("type", "project_id", "client_email", "private_key")
        if (o.optString("type") != "service_account" || names.any { o.optString(it).isBlank() }) wrong(FirebaseConfig.Problem.NOT_KEY)
        if (o.getString("project_id") != project) wrong(FirebaseConfig.Problem.OTHER_PROJECT)
        val small = JSONObject().also { s -> names.forEach { s.put(it, o.getString(it)) } }
        return java.util.Base64.getEncoder().encodeToString(small.toString().toByteArray())
    }
}

/** What the app needs from google-services.json. None of it is secret, but it belongs to the user's own project. */
data class FirebaseConfig(val project: String, val appId: String, val apiKey: String, val sender: String) {
    fun json(): String = JSONObject().put("p", project).put("a", appId).put("k", apiKey).put("s", sender).toString()

    enum class Problem { NOT_JSON, SERVER_KEY, OTHER_APP, NOT_KEY, PHONE_FILE, OTHER_PROJECT }
    class Wrong(val problem: Problem) : Exception(problem.name)

    companion object {
        fun saved(s: String?): FirebaseConfig? = runCatching { JSONObject(s!!).run { FirebaseConfig(getString("p"), getString("a"), getString("k"), getString("s")) } }.getOrNull()

        fun parse(text: String, packageName: String): FirebaseConfig {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: throw Wrong(Problem.NOT_JSON)
            // The two files are easily mixed up, and this one must never stay on the phone.
            if (o.optString("type") == "service_account" || o.has("private_key")) throw Wrong(Problem.SERVER_KEY)
            val info = o.optJSONObject("project_info") ?: throw Wrong(Problem.NOT_JSON)
            val clients = o.optJSONArray("client") ?: throw Wrong(Problem.NOT_JSON)
            for (i in 0 until clients.length()) {
                val c = clients.optJSONObject(i) ?: continue
                val ci = c.optJSONObject("client_info") ?: continue
                if (ci.optJSONObject("android_client_info")?.optString("package_name") != packageName) continue
                val key = c.optJSONArray("api_key")?.optJSONObject(0)?.optString("current_key").orEmpty()
                val r = FirebaseConfig(info.optString("project_id"), ci.optString("mobilesdk_app_id"), key, info.optString("project_number"))
                if (listOf(r.project, r.appId, r.apiKey, r.sender).any { it.isBlank() } || !Regex("[a-z0-9-]{4,64}").matches(r.project)) throw Wrong(Problem.NOT_JSON)
                return r
            }
            throw Wrong(Problem.OTHER_APP)
        }
    }
}

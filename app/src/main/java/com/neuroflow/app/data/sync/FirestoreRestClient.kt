package com.neuroflow.app.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class FirestoreRestException(
    val httpCode: Int,
    val status: String,
    override val message: String
) : Exception(message)

/**
 * Lightweight HTTPS REST v1 client for Cloud Firestore.
 * Used as a transparent fallback when the Android Firestore SDK's gRPC/HTTP2
 * stream stalls or fails (`UNAVAILABLE` / `DEADLINE_EXCEEDED` / timeout) on
 * networks where standard HTTPS REST works cleanly.
 */
internal object FirestoreRestClient {

    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 25_000
    private const val BASE_ORIGIN = "https://firestore.googleapis.com/v1"

    suspend fun getDocument(
        projectId: String,
        databaseId: String,
        idToken: String,
        relativePath: String
    ): Map<String, Any?>? = withContext(Dispatchers.IO) {
        val url = "$BASE_ORIGIN/${docResourceName(projectId, databaseId, relativePath, encodeSegments = true)}"
        val (code, body) = executeRequest("GET", url, idToken, payload = null)
        if (code == 404) return@withContext null
        if (code !in 200..299) throw parseError(code, body)
        val json = JSONObject(body)
        val fields = json.optJSONObject("fields") ?: return@withContext emptyMap()
        decodeDocumentFields(fields)
    }

    suspend fun listCollection(
        projectId: String,
        databaseId: String,
        idToken: String,
        relativeCollectionPath: String
    ): List<Pair<String, Map<String, Any?>>> = withContext(Dispatchers.IO) {
        val encodedCol = encodePath(relativeCollectionPath)
        val baseUrl = "$BASE_ORIGIN/projects/$projectId/databases/$databaseId/documents/$encodedCol"
        val results = mutableListOf<Pair<String, Map<String, Any?>>>()
        var pageToken: String? = null

        do {
            val query = buildString {
                append("?pageSize=300")
                if (!pageToken.isNullOrBlank()) {
                    append("&pageToken=").append(URLEncoder.encode(pageToken, "UTF-8"))
                }
            }
            val (code, body) = executeRequest("GET", baseUrl + query, idToken, payload = null)
            if (code == 404) return@withContext emptyList()
            if (code !in 200..299) throw parseError(code, body)

            val json = JSONObject(body)
            val docs = json.optJSONArray("documents")
            if (docs != null) {
                for (i in 0 until docs.length()) {
                    val doc = docs.optJSONObject(i) ?: continue
                    val fullName = doc.optString("name", "")
                    val docId = fullName.substringAfterLast('/')
                    if (docId.isBlank()) continue
                    val fields = doc.optJSONObject("fields")?.let(::decodeDocumentFields) ?: emptyMap()
                    results.add(docId to fields)
                }
            }
            pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
        } while (pageToken != null)

        results
    }

    suspend fun setDocument(
        projectId: String,
        databaseId: String,
        idToken: String,
        relativePath: String,
        data: Map<String, Any?>,
        mergeFieldPaths: List<String>? = null,
        deleteFieldPaths: List<String> = emptyList()
    ) = withContext(Dispatchers.IO) {
        val write = buildWriteObject(
            projectId = projectId,
            databaseId = databaseId,
            relativePath = relativePath,
            data = data,
            mergeFieldPaths = mergeFieldPaths,
            deleteFieldPaths = deleteFieldPaths
        )
        commitWrites(projectId, databaseId, idToken, listOf(write))
    }

    suspend fun batchSetDocuments(
        projectId: String,
        databaseId: String,
        idToken: String,
        writes: List<Pair<String, Map<String, Any?>>>
    ) = withContext(Dispatchers.IO) {
        if (writes.isEmpty()) return@withContext
        for (chunk in writes.chunked(400)) {
            val writeObjects = chunk.map { (path, data) ->
                buildWriteObject(
                    projectId = projectId,
                    databaseId = databaseId,
                    relativePath = path,
                    data = data
                )
            }
            commitWrites(projectId, databaseId, idToken, writeObjects)
        }
    }

    suspend fun deleteDocument(
        projectId: String,
        databaseId: String,
        idToken: String,
        relativePath: String
    ) = withContext(Dispatchers.IO) {
        val url = "$BASE_ORIGIN/${docResourceName(projectId, databaseId, relativePath, encodeSegments = true)}"
        val (code, body) = executeRequest("DELETE", url, idToken, payload = null)
        if (code == 404 || code in 200..299) return@withContext
        throw parseError(code, body)
    }

    suspend fun deleteCollection(
        projectId: String,
        databaseId: String,
        idToken: String,
        relativeCollectionPath: String
    ) = withContext(Dispatchers.IO) {
        val encodedCol = encodePath(relativeCollectionPath)
        val baseUrl = "$BASE_ORIGIN/projects/$projectId/databases/$databaseId/documents/$encodedCol"
        val docNames = mutableListOf<String>()
        var pageToken: String? = null

        do {
            val query = buildString {
                append("?pageSize=300&mask.fieldPaths=__name__")
                if (!pageToken.isNullOrBlank()) {
                    append("&pageToken=").append(URLEncoder.encode(pageToken, "UTF-8"))
                }
            }
            val (code, body) = executeRequest("GET", baseUrl + query, idToken, payload = null)
            if (code == 404) return@withContext
            if (code !in 200..299) throw parseError(code, body)

            val json = JSONObject(body)
            val docs = json.optJSONArray("documents")
            if (docs != null) {
                for (i in 0 until docs.length()) {
                    val name = docs.optJSONObject(i)?.optString("name", "").orEmpty()
                    if (name.isNotBlank()) docNames.add(name)
                }
            }
            pageToken = json.optString("nextPageToken", "").takeIf { it.isNotBlank() }
        } while (pageToken != null)

        for (chunk in docNames.chunked(400)) {
            val writes = chunk.map { fullName ->
                JSONObject().apply { put("delete", fullName) }
            }
            commitWrites(projectId, databaseId, idToken, writes)
        }
    }

    private fun buildWriteObject(
        projectId: String,
        databaseId: String,
        relativePath: String,
        data: Map<String, Any?>,
        mergeFieldPaths: List<String>? = null,
        deleteFieldPaths: List<String> = emptyList()
    ): JSONObject {
        val fullName = docResourceName(projectId, databaseId, relativePath, encodeSegments = false)
        val cleanFields = data.filterValues { it != null }
        val docObj = JSONObject().apply {
            put("name", fullName)
            put("fields", encodeDocumentFields(cleanFields))
        }
        return JSONObject().apply {
            put("update", docObj)
            val maskPaths = (mergeFieldPaths.orEmpty() + deleteFieldPaths).distinct()
            if (mergeFieldPaths != null || deleteFieldPaths.isNotEmpty()) {
                put("updateMask", JSONObject().apply {
                    put("fieldPaths", JSONArray(maskPaths))
                })
            }
        }
    }

    private fun commitWrites(
        projectId: String,
        databaseId: String,
        idToken: String,
        writes: List<JSONObject>
    ) {
        if (writes.isEmpty()) return
        val url = "$BASE_ORIGIN/projects/$projectId/databases/$databaseId/documents:commit"
        val body = JSONObject().apply {
            put("writes", JSONArray().apply {
                writes.forEach { put(it) }
            })
        }.toString()
        val (code, responseBody) = executeRequest("POST", url, idToken, body)
        if (code !in 200..299) throw parseError(code, responseBody)
    }

    private fun executeRequest(
        method: String,
        urlString: String,
        idToken: String,
        payload: String?
    ): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Authorization", "Bearer $idToken")
            setRequestProperty("Accept", "application/json")
            if (payload != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
        }
        return try {
            if (payload != null) {
                conn.outputStream.use { os ->
                    os.write(payload.toByteArray(Charsets.UTF_8))
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            code to responseText
        } catch (e: IOException) {
            throw IOException("HTTPS network error during $method: ${e.message}", e)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseError(httpCode: Int, responseBody: String): FirestoreRestException {
        val parsed = runCatching { JSONObject(responseBody).optJSONObject("error") }.getOrNull()
        val status = parsed?.optString("status").orEmpty().ifBlank { "HTTP_$httpCode" }
        val msg = parsed?.optString("message").orEmpty().ifBlank {
            responseBody.take(180).ifBlank { "Firestore HTTP $httpCode" }
        }
        return FirestoreRestException(httpCode, status, "Firestore REST $status ($httpCode): $msg")
    }

    internal fun docResourceName(
        projectId: String,
        databaseId: String,
        relativePath: String,
        encodeSegments: Boolean
    ): String {
        val path = if (encodeSegments) encodePath(relativePath) else relativePath.trimStart('/')
        return "projects/$projectId/databases/$databaseId/documents/$path"
    }

    internal fun encodePath(relativePath: String): String =
        relativePath.trim('/')
            .split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }

    internal fun encodeDocumentFields(data: Map<String, Any?>): JSONObject =
        JSONObject().apply {
            data.forEach { (key, value) ->
                if (value != null) {
                    put(key, encodeFirestoreValue(value))
                }
            }
        }

    internal fun encodeFirestoreValue(value: Any?): JSONObject = JSONObject().apply {
        when (value) {
            null -> put("nullValue", JSONObject.NULL)
            is Boolean -> put("booleanValue", value)
            is Int, is Long, is Short, is Byte -> put("integerValue", (value as Number).toLong().toString())
            is Float, is Double -> {
                val d = (value as Number).toDouble()
                if (d.isFinite()) put("doubleValue", d) else put("doubleValue", 0.0)
            }
            is Number -> put("doubleValue", value.toDouble())
            is String -> put("stringValue", value)
            is Map<*, *> -> {
                val mapFields = JSONObject()
                value.forEach { (k, v) ->
                    if (k is String) {
                        mapFields.put(k, encodeFirestoreValue(v))
                    }
                }
                put("mapValue", JSONObject().apply { put("fields", mapFields) })
            }
            is Iterable<*> -> {
                val arr = JSONArray()
                var count = 0
                value.forEach { item ->
                    arr.put(encodeFirestoreValue(item))
                    count++
                }
                put("arrayValue", JSONObject().apply {
                    if (count > 0) put("values", arr)
                })
            }
            else -> put("stringValue", value.toString())
        }
    }

    internal fun decodeDocumentFields(fields: JSONObject): Map<String, Any?> = buildMap {
        val keys = fields.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val valueObj = fields.optJSONObject(key) ?: continue
            put(key, decodeFirestoreValue(valueObj))
        }
    }

    internal fun decodeFirestoreValue(valueObj: JSONObject): Any? = when {
        valueObj.has("stringValue") -> valueObj.optString("stringValue")
        valueObj.has("booleanValue") -> valueObj.optBoolean("booleanValue")
        valueObj.has("integerValue") -> valueObj.optString("integerValue").toLongOrNull() ?: 0L
        valueObj.has("doubleValue") -> valueObj.optDouble("doubleValue")
        valueObj.has("nullValue") -> null
        valueObj.has("mapValue") -> {
            val nested = valueObj.optJSONObject("mapValue")?.optJSONObject("fields")
            if (nested != null) decodeDocumentFields(nested) else emptyMap<String, Any?>()
        }
        valueObj.has("arrayValue") -> {
            val values = valueObj.optJSONObject("arrayValue")?.optJSONArray("values")
            if (values != null) {
                List(values.length()) { idx ->
                    values.optJSONObject(idx)?.let(::decodeFirestoreValue)
                }
            } else {
                emptyList<Any?>()
            }
        }
        else -> null
    }
}

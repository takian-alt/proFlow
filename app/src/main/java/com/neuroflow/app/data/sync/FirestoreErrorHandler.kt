package com.neuroflow.app.data.sync

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()

    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

internal fun friendlyFirestoreMessage(exception: Throwable, fallback: String): String {
    val restException = generateSequence(exception) { it.cause }
        .filterIsInstance<FirestoreRestException>()
        .firstOrNull()
    if (restException != null) {
        return when (restException.status) {
            "PERMISSION_DENIED" ->
                "Cloud sync permission denied. Please sign out and sign in again. (${restException.message})"
            "UNAUTHENTICATED" ->
                "Session expired. Please sign in with Google again. (${restException.message})"
            "NOT_FOUND" ->
                "Cloud backup database not found. (${restException.message})"
            "RESOURCE_EXHAUSTED" ->
                "Daily Cloud Firestore quota exceeded. Please try again later."
            "UNAVAILABLE", "DEADLINE_EXCEEDED" ->
                "Cloud Firestore is currently unreachable (${restException.status}). Check your internet connection and retry."
            else -> restException.message
        }
    }

    val firestoreException = generateSequence(exception) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
    val detail = (firestoreException?.localizedMessage ?: exception.localizedMessage)
        ?.takeIf { it.isNotBlank() }
        ?.take(140)
    return when (firestoreException?.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "Cloud sync permission denied. Please sign out and sign in again.${detail?.let { " ($it)" } ?: ""}"
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            "Cloud Firestore is currently unreachable (${firestoreException.code.name}). Check your internet connection and retry.${detail?.let { " ($it)" } ?: ""}"
        FirebaseFirestoreException.Code.NOT_FOUND ->
            "Cloud backup database not found. Verify Firebase setup and try again.${detail?.let { " ($it)" } ?: ""}"
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
            "Daily Cloud Firestore quota exceeded. Please try again later."
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            "Session expired. Please sign in with Google again."
        else -> firestoreException?.localizedMessage ?: exception.localizedMessage ?: fallback
    }
}

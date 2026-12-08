package com.neuroflow.app.data.sync

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class FirestoreRestClientTest : StringSpec({

    "encodeDocumentFields and decodeDocumentFields round-trip primitives, nested maps, and lists" {
        val original = mapOf<String, Any?>(
            "id" to "task-1",
            "count" to 42,
            "createdAt" to 1_760_000_000_000L,
            "isComplete" to true,
            "ratio" to 1.25,
            "tags" to listOf("deep", "focus"),
            "emptyList" to emptyList<String>(),
            "meta" to mapOf(
                "backupId" to "b-1",
                "taskCount" to 5
            )
        )

        val encoded = FirestoreRestClient.encodeDocumentFields(original)
        val decoded = FirestoreRestClient.decodeDocumentFields(encoded)

        decoded["id"] shouldBe "task-1"
        decoded["count"] shouldBe 42L
        decoded["createdAt"] shouldBe 1_760_000_000_000L
        decoded["isComplete"] shouldBe true
        decoded["ratio"] shouldBe 1.25
        decoded["tags"] shouldBe listOf("deep", "focus")
        decoded["emptyList"] shouldBe emptyList<Any?>()
        @Suppress("UNCHECKED_CAST")
        val nested = decoded["meta"] as Map<String, Any?>
        nested["backupId"] shouldBe "b-1"
        nested["taskCount"] shouldBe 5L
    }

    "encodePath preserves hierarchy while encoding segment characters" {
        FirestoreRestClient.encodePath("users/uid-1/backups/b 1/appCategoryRules/com.example.app") shouldBe
            "users/uid-1/backups/b%201/appCategoryRules/com.example.app"
    }

    "friendlyFirestoreMessage surfaces FirestoreRestException status cleanly" {
        val permEx = Exception(
            "outer",
            FirestoreRestException(403, "PERMISSION_DENIED", "Firestore REST PERMISSION_DENIED (403): Missing permissions")
        )
        val msg = friendlyFirestoreMessage(permEx, "Upload failed")
        msg.contains("PERMISSION_DENIED") shouldBe true

        val unauthEx = FirestoreRestException(401, "UNAUTHENTICATED", "Token expired")
        friendlyFirestoreMessage(unauthEx, "Upload failed").contains("Session expired") shouldBe true
    }
})

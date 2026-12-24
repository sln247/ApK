suspend fun triggerServerSync(panelId: String? = null): Result<String> =
        postBackend(
            path = "/v1/cloud/sync/trigger",
            payload = JSONObject().apply {
                if (!panelId.isNullOrBlank()) put("panelId", panelId)
            }
        ).map { json ->
            val synced = json.optInt("syncedCount", 0)
            val online = json.optInt("onlineCount", 0)
            val syncStatus = json.optString("syncStatus", "UNKNOWN").uppercase()
            val ok = json.optBoolean("ok", false)
            val diagnostic = sequenceOf(
                json.optString("error"),
                json.optString("message"),
                json.optString("completenessReason")
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            // A successful HTTP response is not proof of a complete subscriber snapshot.
            // The backend deliberately returns HTTP 200 with syncStatus=PARTIAL when
            // it preserves the previous valid snapshot after a panel/parser failure.
            if (!ok || syncStatus != "SYNCED" || synced <= 0) {
                val detail = diagnostic.ifBlank {
                    "The ISP Panel did not return a complete, non-empty subscriber snapshot."
                }
                throw IllegalStateException(
                    "Cloud sync was not completed (status=$syncStatus, parsed=$synced). $detail"
                )
            }

            "Cloud Worker synced $synced subscribers ($online online)."
        }

    
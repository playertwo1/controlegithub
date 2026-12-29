package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject

/** Respostas sintéticas das três leituras que decidem o merge: PR, regras da base e atraso. */
internal data class MergeReadinessFixture(
    val sha: String = "a".repeat(40),
    val status: Int = 200,
    val gitHubState: String = "CLEAN",
    val isDraft: Boolean = false,
    val checks: Map<String, String> = mapOf("build" to "SUCCESS"),
    val behindBy: Int = 0,
) {
    fun respond(firstLine: String): Pair<Int, String>? =
        when {
            firstLine.startsWith("POST /graphql") -> status to pullRequest()
            firstLine.contains("/rules/branches/") -> 200 to "[]"
            firstLine.contains("/compare/") -> 200 to """{"behind_by":$behindBy}"""
            else -> null
        }

    private fun pullRequest(): String {
        val nodes =
            checks.map { (name, conclusion) ->
                JSONObject()
                    .put("__typename", "CheckRun")
                    .put("name", name)
                    .put("status", "COMPLETED")
                    .put("conclusion", conclusion)
                    .put("isRequired", false)
            }
        val rollup = JSONObject().put("contexts", JSONObject().put("nodes", JSONArray(nodes)))
        val commit = JSONObject().put("oid", sha).put("statusCheckRollup", if (checks.isEmpty()) JSONObject.NULL else rollup)
        val pullRequest =
            JSONObject()
                .put("state", "OPEN")
                .put("isDraft", isDraft)
                .put("mergeable", "MERGEABLE")
                .put("mergeStateStatus", gitHubState)
                .put("reviewDecision", JSONObject.NULL)
                .put("headRefOid", sha)
                .put("baseRefName", "main")
                .put("commits", JSONObject().put("nodes", JSONArray().put(JSONObject().put("commit", commit))))
        return JSONObject().put("data", JSONObject().put("repository", JSONObject().put("pullRequest", pullRequest))).toString()
    }
}

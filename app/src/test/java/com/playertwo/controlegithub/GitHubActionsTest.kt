package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GitHubActionsTest {
    @Test
    fun workflowEventLabelMapsCommonWebhookEventsToPortuguese() {
        assertEquals("Push", workflowEventLabel("push"))
        assertEquals("Pull request", workflowEventLabel("pull_request"))
        assertEquals("Pull request (destino)", workflowEventLabel("pull_request_target"))
        assertEquals("Execução manual", workflowEventLabel("workflow_dispatch"))
        assertEquals("Chamada de workflow", workflowEventLabel("workflow_call"))
        assertEquals("Após outro workflow", workflowEventLabel("workflow_run"))
        assertEquals("Agendado", workflowEventLabel("schedule"))
        assertEquals("Release", workflowEventLabel("release"))
        assertEquals("Issue", workflowEventLabel("issues"))
        assertEquals("Comentário em issue", workflowEventLabel("issue_comment"))
        assertEquals("Revisão de pull request", workflowEventLabel("pull_request_review"))
        assertEquals("Fila de merge", workflowEventLabel("merge_group"))
        assertEquals("Disparo externo", workflowEventLabel("repository_dispatch"))
        assertEquals("Criação de branch ou tag", workflowEventLabel("create"))
        assertEquals("Remoção de branch ou tag", workflowEventLabel("delete"))
        assertEquals("Implantação", workflowEventLabel("deployment"))
        assertEquals("Implantação", workflowEventLabel("deployment_status"))
        assertEquals("Push", workflowEventLabel("PUSH"))
    }

    @Test
    fun unknownEventAndStatusFallbacksNeverInterpolateRawApiCodes() {
        val rawCode = "future_api_code_xyz"
        assertEquals("Outro evento", workflowEventLabel(rawCode))
        assertFalse(workflowEventLabel(rawCode).contains(rawCode))

        assertEquals("Estado desconhecido", workflowStateLabel(rawCode))
        assertFalse(workflowStateLabel(rawCode).contains(rawCode))

        assertEquals("Estado desconhecido", workflowRunStatusLabel(rawCode))
        assertFalse(workflowRunStatusLabel(rawCode).contains(rawCode))

        assertEquals("Conclusão desconhecida", workflowConclusionLabel(rawCode))
        assertFalse(workflowConclusionLabel(rawCode).contains(rawCode))

        assertEquals("Estado desconhecido", actionJobStatusLabel(rawCode))
        assertFalse(actionJobStatusLabel(rawCode).contains(rawCode))
    }
}

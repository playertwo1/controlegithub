package com.playertwo.controlegithub

enum class PullRequestMergeMethod(
    val apiValue: String,
    val label: String,
    val description: String,
) {
    MERGE("merge", "Merge commit", "Mantém todos os commits e cria um commit de merge."),
    SQUASH("squash", "Squash", "Combina todos os commits em um único commit."),
    REBASE("rebase", "Rebase", "Reaplica os commits diretamente sobre a branch de destino."),
}

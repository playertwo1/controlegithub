package com.playertwo.controlegithub

private val repositoryNamePattern = Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+")

internal fun githubRepositoryBrowserUrl(fullName: String): String? {
    if (!repositoryNamePattern.matches(fullName)) return null
    if (fullName.substringAfter('/') in setOf(".", "..")) return null
    return "https://github.com/$fullName"
}

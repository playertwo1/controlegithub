package com.playertwo.controlegithub

import java.util.Locale

/** Impede que uma leitura iniciada antes do logout regrave o cache da conta que saiu. Vale para o processo inteiro. */
internal object AccountCacheWriteBarrier {
    private val lock = Any()
    private val closedAccounts = mutableSetOf<String>()
    private val lastClosure = mutableMapOf<String, Long>()
    private var closures = 0L

    fun <T> closeAndRun(
        accountLogin: String,
        block: () -> T,
    ): T =
        synchronized(lock) {
            val account = normalize(accountLogin)
            closedAccounts += account
            lastClosure[account] = ++closures
            block()
        }

    fun reopen(accountLogin: String) {
        synchronized(lock) {
            closedAccounts -= normalize(accountLogin)
        }
    }

    /** Marca o momento atual, para [reopenUnlessClosedSince]. */
    fun mark(): Long = synchronized(lock) { closures }

    /**
     * Reabre a conta e devolve `true` só se ela não saiu depois de [mark]. Sair e entrar de novo
     * também devolve `false`: quem começou antes pertence à sessão antiga.
     */
    fun reopenUnlessClosedSince(
        accountLogin: String,
        mark: Long,
    ): Boolean =
        synchronized(lock) {
            val account = normalize(accountLogin)
            val stillSameSession = (lastClosure[account] ?: 0L) <= mark
            if (stillSameSession) closedAccounts -= account
            stillSameSession
        }

    fun isClosed(accountLogin: String): Boolean =
        synchronized(lock) {
            normalize(accountLogin) in closedAccounts
        }

    fun <T> withOpenAccounts(
        accountLogins: Set<String>,
        block: (Set<String>) -> T,
    ): T =
        synchronized(lock) {
            block(accountLogins.mapTo(mutableSetOf(), ::normalize) - closedAccounts)
        }

    private fun normalize(accountLogin: String): String = accountLogin.trim().lowercase(Locale.ROOT)
}

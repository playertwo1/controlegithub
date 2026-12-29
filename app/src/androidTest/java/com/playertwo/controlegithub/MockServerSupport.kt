package com.playertwo.controlegithub

import java.io.IOException
import java.net.Socket

/**
 * Atende uma conexão do servidor falso e a fecha no fim.
 *
 * O app cancela requisições ao trocar de filtro, sair da tela ou restaurar o estado. A escrita em uma
 * conexão já fechada lança [IOException] ("Broken pipe"), que não pode encerrar o servidor: as
 * requisições seguintes ficariam sem resposta. Outras exceções continuam sendo propagadas.
 */
internal inline fun Socket.serve(handle: (Socket) -> Unit) {
    try {
        use(handle)
    } catch (_: IOException) {
        // O cliente desistiu desta requisição.
    }
}

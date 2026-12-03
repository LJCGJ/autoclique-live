package com.autoclique.live.service

/**
 * Cor amostrada na mira, presa à coordenada em que foi lida.
 *
 * A cor só vale para o pixel de onde saiu: qualquer movimento da mira a
 * descarta, seja ela herdada do ponto em edição ou recém-gravada. Sem isso o
 * gatilho ficaria comparando a tela com a cor de outro lugar.
 */
class PickedColor {
    var color: Int? = null
        private set

    private var x = 0
    private var y = 0

    fun set(color: Int, x: Int, y: Int) {
        this.color = color
        this.x = x
        this.y = y
    }

    fun movedTo(x: Int, y: Int) {
        if (x != this.x || y != this.y) color = null
    }

    fun clear() {
        color = null
    }
}

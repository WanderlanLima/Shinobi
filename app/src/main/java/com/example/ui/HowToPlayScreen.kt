package com.example.ui

import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.BattleFx
import com.example.engine.rules.BalanceStore
import com.example.engine.rules.PassiveKey
import com.example.ui.theme.ShinobiAmberLight
import com.example.ui.theme.ShinobiBgDeep
import com.example.ui.theme.ShinobiBorderLight
import com.example.ui.theme.ShinobiSurface
import com.example.ui.theme.ShinobiTextMuted
import com.example.ui.theme.ShinobiTextPrimary
import com.example.ui.theme.ShinobiTextSecondary
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Tela "Como jogar": as regras do jogo de mira, com os números da tabela de equilíbrio
 * em uso (mudou a tabela, muda o texto) e as bandanas de efeito iguais às da batalha.
 */
@Composable
fun HowToPlayScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val table = BalanceStore.current
    val r = table.rules
    val st = r.statuses
    val pa = r.passives
    val el = r.elements
    // Chakra aparece na batalha numa escala de 0 a 1000.
    fun ck(v: Float) = (v * 10).roundToInt()
    val ptBr = Locale.forLanguageTag("pt-BR")
    fun x(v: Float) = String.format(ptBr, "%.2f", v).trimEnd('0').trimEnd(',')
    fun pct(v: Float) = "${(v * 100).roundToInt()}%"
    fun turns(n: Int) = if (n == 1) "1 turno" else "$n turnos"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ShinobiBgDeep)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Como jogar",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = ShinobiAmberLight,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Fechar", tint = ShinobiTextSecondary)
                }
            }

            Section("Mira e vento") {
                Line("Arraste para trás a partir do seu ninja e solte para atirar. Quanto mais longe arrastar, mais forte o tiro.")
                Line("O vento, mostrado no alto da tela, empurra o tiro durante o voo. O tiro abre buracos no terreno.")
                Line("Antes de atirar, você pode andar um pouco para escolher a posição.")
            }

            Section("Acerto, crítico e combo") {
                Line("Acertar o corpo do inimigo faz o seu ninja correr até ele e começar o combo de perseguição.")
                Line("Acertar a parte de cima do corpo (cabeça e ombros) é crítico: dano ×${x(r.critMultiplier)}.")
                Line("Tiro que cai perto ainda pega de raspão: ${pct(r.splashFactor)} do dano.")
                Line("Toque no momento certo: durante o combo aparece um anel fechando. Toque quando ele estiver quase fechado para dar +${pct(r.comboTapBonus)} de dano.")
            }

            Section("Chakra, jutsu e Ôgi") {
                Line("Você ganha ${ck(r.chakraPerTurn)} de chakra no começo de cada turno, mais ${ck(r.chakraOnHit)} quando acerta o ataque ou ${ck(r.chakraOnMiss)} quando erra.")
                Line("Jutsu: custa ${r.skillCost * 10} de chakra e dá dano ×${x(r.skillMultiplier)}.")
                Line("Ôgi: o golpe supremo, precisa do chakra cheio (1000) e dá dano ×${x(r.ultimateMultiplier)}.")
                Line("Na tela de escolha, cada golpe mostra o formato do tiro, a força e os efeitos que aplica.")
            }

            Section("Formato do tiro") {
                Line("Um alvo: tiro normal.")
                Line("Atravessa: acerta em cheio o primeiro inimigo e de raspão quem estiver no caminho.")
                Line("Área: explosão grande, acerta em cheio o alvo e de raspão quem estiver perto.")
            }

            Section("Elementos") {
                Line("Cada elemento muda o tiro:")
                Line("• Vento: sente só ${pct(el.windResistWind)} do vento do mapa.")
                Line("• Relâmpago: tiro mais rápido e mais reto.")
                Line("• Água: o tiro quica ${if (el.waterBounces == 1) "uma vez" else "${el.waterBounces} vezes"} no chão antes de explodir.")
                Line("• Fogo: o chão atingido fica em chamas por ${turns(el.fireTurns)} (${el.fireDamage} de dano em quem estiver nele).")
                Line("• Terra: abre buracos maiores no terreno.")
                Line("Vantagem: Fogo vence Vento, Vento vence Relâmpago, Relâmpago vence Terra, Terra vence Água e Água vence Fogo. Quem tem vantagem dá ${pct(el.advantage)} a mais de dano.")
            }

            Section("Efeitos (as bandanas)") {
                Line("Cada efeito aparece numa bandana acima da vida do ninja. Placa prateada é efeito ruim, placa dourada é benefício. O número na moeda é quantos turnos faltam.")
                Effect(BattleFx.StatusLook(burn = st.burnTurns, poison = 0, paralyzed = false, sealed = false, slowed = false, suppress = 0, shield = 0, immune = false, ironWillReady = false),
                    "Perde ${r.burnDamage} de vida no começo de cada turno, por ${turns(st.burnTurns)}.")
                Effect(BattleFx.StatusLook(burn = 0, poison = st.poisonTurns, paralyzed = false, sealed = false, slowed = false, suppress = 0, shield = 0, immune = false, ironWillReady = false),
                    "Perde ${r.poisonDamage} de vida no começo de cada turno, por ${turns(st.poisonTurns)}.")
                Effect(BattleFx.StatusLook(burn = 0, poison = 0, paralyzed = true, sealed = false, slowed = false, suppress = 0, shield = 0, immune = false, ironWillReady = false),
                    "Só vem do Ôgi. No 1 contra 1, não anda nem usa jutsu ou Ôgi, mas ainda atira. Em equipes, perde a vez. Depois, fica ${turns(st.paralysisImmunityTurns)} sem poder ser paralisado.")
                Effect(BattleFx.StatusLook(burn = 0, poison = 0, paralyzed = false, sealed = true, slowed = false, suppress = 0, shield = 0, immune = false, ironWillReady = false),
                    "Não pode usar jutsu nem Ôgi por ${turns(st.sealTurns)}.")
                Effect(BattleFx.StatusLook(burn = 0, poison = 0, paralyzed = false, sealed = false, slowed = true, suppress = 0, shield = 0, immune = false, ironWillReady = false),
                    "Anda só metade da distância por ${turns(st.slowTurns)}.")
                Effect(BattleFx.StatusLook(burn = 0, poison = 0, paralyzed = false, sealed = false, slowed = false, suppress = st.suppressTurns, shield = 0, immune = false, ironWillReady = false),
                    "Recebe ${pct(st.suppressExtraDamage)} a mais de dano por ${turns(st.suppressTurns)}.")
                Effect(BattleFx.StatusLook(burn = 0, poison = 0, paralyzed = false, sealed = false, slowed = false, suppress = 0, shield = pa.barrierShield, immune = false, ironWillReady = false),
                    "Escudo: absorve dano antes da vida.")
                Effect(BattleFx.StatusLook(burn = 0, poison = 0, paralyzed = false, sealed = false, slowed = false, suppress = 0, shield = 0, immune = true, ironWillReady = false),
                    "Não pode ser paralisado de novo por enquanto.")
                Effect(BattleFx.StatusLook(burn = 0, poison = 0, paralyzed = false, sealed = false, slowed = false, suppress = 0, shield = 0, immune = false, ironWillReady = true),
                    "Vontade de Ferro pronta: o próximo efeito ruim será ignorado.")
            }

            Section("Passivas") {
                Line("Cada ninja tem uma passiva, que funciona sozinha:")
                PassiveKey.entries.forEach { p ->
                    val extra = when (p) {
                        PassiveKey.SHARP_EYE -> " (crítico ×${x(r.critMultiplier + pa.sharpEyeCritBonus)})"
                        PassiveKey.SWIFT -> " (+${pct(pa.swiftMoveBonus)})"
                        PassiveKey.CHAKRA_FOCUS -> " (+${ck(pa.chakraFocusOnMiss)})"
                        PassiveKey.BARRIER -> " (${pa.barrierShield} de escudo)"
                        PassiveKey.IRON_WILL -> ""
                    }
                    Line("• ${p.label}: ${p.description.trimEnd('.')}$extra.")
                }
            }

            Section("Lava") {
                Line("A partir do turno ${r.lavaStartRound}, a lava vulcânica começa a subir a cada turno. O jogo avisa antes.")
                Line("Quem começa o turno com os pés na lava perde ${r.lavaDamage} de vida. Procure os lugares altos.")
            }

            Section("Computador") {
                Line("No menu, escolha a IA Fácil, Médio ou Difícil. No Difícil, o computador mira melhor, lê o vento e procura a cabeça.")
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 640.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ShinobiSurface.copy(alpha = 0.92f))
            .border(1.dp, ShinobiBorderLight, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = ShinobiTextPrimary,
        )
        content()
    }
}

@Composable
private fun Line(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
        color = ShinobiTextSecondary,
    )
}

/** Uma bandana igual à da batalha, com a explicação ao lado. */
@Composable
private fun Effect(look: BattleFx.StatusLook, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(modifier = Modifier.width(150.dp).height(36.dp)) {
            // A bandana é desenhada em unidades do mundo da batalha (~200 de largura).
            val scale = size.width / 200f
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                nc.save()
                nc.scale(scale, scale)
                BattleFx.drawBadges(nc, 100f, size.height / scale / 2f + 15f, look, Typeface.DEFAULT_BOLD, 0.6f)
                nc.restore()
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
            color = ShinobiTextMuted,
            modifier = Modifier.weight(1f),
        )
    }
}

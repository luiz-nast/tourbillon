package com.implacavel.alarme

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZonedDateTime

/** A navegação (o resto é de cada tela): a pilha de telas, com o voltar do sistema; e abre a tela do alarme no teste direto ("Ring first" desligado). */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A partida do processo ([App]) já rearma; aqui é a reserva dela, e vale também com o processo vivo. Só ao abrir, não ao girar o celular
        if (savedInstanceState == null) Agendador.reagendarTodos(this)
        // O app é claro: ícones escuros nas barras do sistema
        enableEdgeToEdge(SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT), SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT))
        setContent { TemaImplacavel { Navegacao() } }
    }
}

/** Depois de uma tela fechar, voltar não vale por este tempo. */
private const val TOQUE_DUPLO_MS = 500L

/** As telas: Main, Editor, Sounds, Settings, AI e Test a chain. O ux.md §1 tem o mapa de quem abre quem. */
private sealed interface Tela {
    data object Principal : Tela
    class Editor(val alarme: Alarme, val novo: Boolean) : Tela
    /** O som de um alarme, vindo do editor: [escolhido] é o que a tela mostra marcado, e [aoEscolher] devolve a escolha pro editor. */
    class SonsDoAlarme(escolhido: String?, val aoEscolher: (String?) -> Unit) : Tela { var escolhido by mutableStateOf(escolhido) }
    data object SonsPadrao : Tela
    data object Ajustes : Tela
    data object Ia : Tela
    data object Teste : Tela
    class Objetos(val escolhido: String?, val aoEscolher: (String) -> Unit) : Tela
}

@Composable
private fun Navegacao() {
    val ctx = LocalContext.current
    // Todas as telas da pilha ficam compostas (só a de cima aparece e responde): o editor guarda o que o dono já mexeu enquanto ele escolhe o som
    val pilha = remember { mutableStateListOf<Tela>(Tela.Principal) }
    // Dois toques podem chegar antes de a tela sair (Save grava na thread da tela): a Principal nunca sai
    var fechouEm by remember { mutableLongStateOf(0L) }
    val fechar = {
        if (pilha.size > 1) pilha.removeAt(pilha.lastIndex)
        fechouEm = SystemClock.uptimeMillis()
    }
    // O segundo de dois toques rápidos na seta dos sons cai na seta do editor, no mesmo lugar, e jogaria fora o que não foi salvo
    val voltar = { if (SystemClock.uptimeMillis() - fechouEm > TOQUE_DUPLO_MS) fechar() }
    BackHandler(pilha.size > 1) { voltar() }

    // No primeiro uso, o diálogo do sistema da permissão de notificação (o alarme é uma notificação de tela cheia)
    val pedirNotificacao = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(Unit) { Poder.NOTIFICACOES.permissaoFaltando(ctx)?.let { pedirNotificacao.launch(Poder.NOTIFICACOES.pedido) } }

    // Teste direto com o app à frente: o Android só mostra o aviso em tela cheia como pop-up, então a tela do alarme abre daqui
    val tocando by AlarmeService.tocando.collectAsStateWithLifecycle()
    LaunchedEffect(tocando) { if (tocando?.pulaToque == true) ctx.startActivity(Intent(ctx, AlarmeActivity::class.java)) }

    val abrirObjetos: AbrirObjetos = { atual, aoEscolher -> pilha += Tela.Objetos(atual, aoEscolher) }

    val somPadrao by Sons.padrao.collectAsStateWithLifecycle()
    lidoAoVoltar { Sons.reler() } // um som pode ter chegado pelo cabo

    Box(Modifier.fillMaxSize()) {
        pilha.forEachIndexed { i, tela ->
            val aberta = i == pilha.lastIndex
            Surface(if (aberta) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearAndSetSemantics { }, color = Cores.fundo) {
                when (tela) {
                    Tela.Principal -> TelaPrincipal(onEditar = { pilha += Tela.Editor(it, novo = Alarmes.buscar(it.id) == null) }, onAjustes = { pilha += Tela.Ajustes })
                    is Tela.Editor -> TelaDoEditor(
                        inicial = tela.alarme,
                        novo = tela.novo,
                        onSalvar = {
                            salvarEAgendar(ctx, it)
                            fechar()
                        },
                        onExcluir = {
                            Agendador.cancelar(ctx, tela.alarme.id)
                            Alarmes.remover(tela.alarme.id)
                            fechar()
                        },
                        onCancelar = { voltar() },
                        onSons = { atual, aoEscolher -> pilha += Tela.SonsDoAlarme(atual, aoEscolher) },
                        onObjetos = abrirObjetos,
                    )
                    is Tela.SonsDoAlarme -> TelaDeSons(tela.escolhido, { tela.escolhido = it; tela.aoEscolher(it) }, paraUmAlarme = true, onVoltar = { voltar() })
                    Tela.SonsPadrao -> TelaDeSons(somPadrao, Sons::escolherPadrao, paraUmAlarme = false, onVoltar = { voltar() })
                    Tela.Ajustes -> TelaDeAjustes(
                        onSons = { pilha += Tela.SonsPadrao },
                        onTeste = { pilha += Tela.Teste },
                        onIa = { pilha += Tela.Ia },
                        onObjetos = abrirObjetos,
                        onVoltar = { voltar() },
                    )
                    Tela.Ia -> TelaDaIa(onVoltar = { voltar() })
                    Tela.Teste -> TelaDoTeste(abrirObjetos, onVoltar = { voltar() })
                    is Tela.Objetos -> TelaDosObjetos(tela.escolhido, { tela.aoEscolher(it); fechar() }, onVoltar = { voltar() })
                }
            }
        }
    }
}

/** Grava o alarme e agenda o próximo toque, avisando em quanto tempo toca. */
internal fun salvarEAgendar(ctx: Context, alarme: Alarme) {
    Alarmes.salvar(alarme)
    val quando = Agendador.agendar(ctx, alarme) ?: return
    Toast.makeText(ctx, "Alarm ${tempoAte(ZonedDateTime.now(), quando)}", Toast.LENGTH_SHORT).show()
}

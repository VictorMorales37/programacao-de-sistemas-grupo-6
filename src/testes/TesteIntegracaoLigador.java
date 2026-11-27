package testes;

import entrada.*;
import interfacegrafica.PainelSimulador;
import ligador.*;
import montador.MontadorModular;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import static testes.Asserts.*;

public final class TesteIntegracaoLigador {
    private static final String PRINCIPAL = """
        PRINCIPAL START 0
        VALOR INTUSE
        RESULTADO INTUSE
        SOMA MACRO &N
          ADD #&N
        MEND
        INICIO +LDA VALOR
          SOMA 2
          +STA RESULTADO
          +J STOP
          END INICIO
        """;
    private static final String DADOS = "DADOS START 0\nINTDEF VALOR,RESULTADO\nVALOR WORD 5\nRESULTADO RESW 1\nEND";
    private static final String LEGADO = "ENTRY 000000\nSTOP 000001\nCODE 000000 010003";

    private static List<IntegradorPrograma.Fonte> fontes() {
        // Nomes de arquivo intencionalmente diferentes dos rótulos START.
        return List.of(new IntegradorPrograma.Fonte(Path.of("arquivo principal.asm"), PRINCIPAL),
            new IntegradorPrograma.Fonte(Path.of("outro nome.asm"), DADOS));
    }

    private static void conferirExecucao(ImagemPrograma imagem, int base) {
        var cpu = imagem.criarCPU();
        for (int i = 0; i < 4; i++) { imagem.validarProximaInstrucao(cpu); cpu.executarPasso(); }
        verdadeiro(imagem.estaConcluido(cpu), "programa termina no STOP");
        igual(7, cpu.lerPalavra(base + 8), "resultado 5+2 no outro módulo");
    }

    void testeFluxoCompletoNosDoisModos() {
        for (var modo : IntegradorPrograma.Relocacao.values())
            conferirExecucao(IntegradorPrograma.carregar(fontes(), 0x100, modo).imagem(), 0x100);
    }

    void testeMisturaAssemblyEObjeto() {
        var objeto = FormatoObjeto.escreverModulo(MontadorModular.montar("DADOS", DADOS));
        var fontes = List.of(fontes().get(0), new IntegradorPrograma.Fonte(Path.of("dados.obj"), objeto));
        conferirExecucao(IntegradorPrograma.carregar(fontes, 0x500, IntegradorPrograma.Relocacao.NO_LIGADOR).imagem(), 0x500);
    }

    void testeProgramaJaLigadoNaInterfaceDeCarga() {
        var p = Ligador.ligar(List.of(MontadorModular.montar("PRINCIPAL", PRINCIPAL), MontadorModular.montar("DADOS", DADOS)));
        var rel = new IntegradorPrograma.Fonte(Path.of("programa.rel"), FormatoObjeto.escreverRelocavel(p));
        conferirExecucao(IntegradorPrograma.carregar(List.of(rel), 0x80000, IntegradorPrograma.Relocacao.NA_CARGA).imagem(), 0x80000);
        lanca(IllegalArgumentException.class, () -> IntegradorPrograma.carregar(List.of(rel, fontes().get(0)), 0,
            IntegradorPrograma.Relocacao.NA_CARGA), "relocável pronto não pode ser misturado a outros módulos");
    }

    void testeNomeAutomaticoSemStartESelecaoVazia() {
        var fonte = new IntegradorPrograma.Fonte(Path.of("123 programa.asm"), "INICIO +J STOP\nEND INICIO");
        var imagem = IntegradorPrograma.carregar(List.of(fonte), 0x100, IntegradorPrograma.Relocacao.NO_LIGADOR).imagem();
        var cpu = imagem.criarCPU(); cpu.executarPasso();
        verdadeiro(imagem.estaConcluido(cpu), "nome de arquivo convertido para identificador");
        lanca(IllegalArgumentException.class, () -> IntegradorPrograma.carregar(List.of(), 0,
            IntegradorPrograma.Relocacao.NO_LIGADOR), "seleção vazia");
    }

    void testeNomeIgnoraStartDentroDeMacroNaoChamada() {
        var fonte = new IntegradorPrograma.Fonte(Path.of("programa.asm"),
            "M MACRO\nFALSO START 0\nMEND\nINICIO +J STOP\nEND INICIO");
        var imagem = IntegradorPrograma.carregar(List.of(fonte), 0, IntegradorPrograma.Relocacao.NO_LIGADOR).imagem();
        var cpu=imagem.criarCPU();cpu.executarPasso();
        verdadeiro(imagem.estaConcluido(cpu), "START em macro não define nome do módulo");
    }

    void testeErroIndicaArquivoComProblema() {
        try {
            IntegradorPrograma.carregar(List.of(new IntegradorPrograma.Fonte(Path.of("quebrado.asm"), "LDA NAO_EXISTE\nEND")),
                0, IntegradorPrograma.Relocacao.NO_LIGADOR);
            throw new AssertionError("deveria rejeitar símbolo indefinido");
        } catch (IllegalArgumentException erro) {
            verdadeiro(erro.getMessage().contains("quebrado.asm"), "informa nome do arquivo");
        }
    }

    private static final class Arquivos implements AutoCloseable {
        final Path pasta = Files.createTempDirectory("integracao-ligador-");
        final Path principal = pasta.resolve("principal com espaços.asm");
        final Path dados = pasta.resolve("dados.asm");
        Arquivos() throws Exception { Files.writeString(principal, PRINCIPAL); Files.writeString(dados, DADOS); }
        List<Path> lista() { return List.of(principal, dados); }
        @Override public void close() throws Exception {
            Files.deleteIfExists(principal); Files.deleteIfExists(dados); Files.delete(pasta);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T campo(PainelSimulador painel, String nome) throws Exception {
        var campo = PainelSimulador.class.getDeclaredField(nome); campo.setAccessible(true);
        return (T) campo.get(painel);
    }

    private static JButton botao(Container pai, String texto) {
        for (Component c : pai.getComponents()) {
            if (c instanceof JButton b && b.getText().equals(texto)) return b;
            if (c instanceof Container filho) { JButton b = botao(filho, texto); if (b != null) return b; }
        }
        return null;
    }

    @FunctionalInterface private interface Acao { void executar() throws Exception; }
    private static void naInterface(Acao acao) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try { acao.executar(); } catch (Exception erro) { throw new RuntimeException(erro); }
        });
    }

    void testeBotoesPassoReinicioENovaCarga() throws Exception {
        try (var arquivos = new Arquivos()) {
            naInterface(() -> {
                var painel = new PainelSimulador(false);
                verdadeiro(botao(painel, "Abrir módulos") != null, "novo acesso está na interface principal");
                TesteIntegracaoLigador.<JTextField>campo(painel, "enderecoCarga").setText("100");
                painel.carregarArquivosModulares(arquivos.lista());
                verdadeiro(painel.obterEstado().contains("ligado e carregado"), "integração concluiu");
                igual(0x100L, painel.obterCPU().obterRegistradores().obterPC().obterValor(), "PC de carga");
                falso(TesteIntegracaoLigador.<JTextArea>campo(painel, "editor").isEditable(), "visualização não é remontada como fonte único");
                for (int i = 0; i < 4; i++) painel.obterBotaoPasso().doClick();
                igual(7, painel.obterCPU().lerPalavra(0x108), "mesmos controles executam programa ligado");
                falso(painel.obterBotaoExecutar().isEnabled(), "concluído desabilita execução");
                TesteIntegracaoLigador.<JTextField>campo(painel, "enderecoCarga").setText("200");
                TesteIntegracaoLigador.<JComboBox<IntegradorPrograma.Relocacao>>campo(painel, "relocacao")
                    .setSelectedItem(IntegradorPrograma.Relocacao.NA_CARGA);
                botao(painel, "Carregar / reiniciar").doClick();
                igual(0x200L, painel.obterCPU().obterRegistradores().obterPC().obterValor(), "reinício aplica nova base");
                igual(0, painel.obterCPU().lerPalavra(0x208), "reinício limpa resultado anterior");
                for (int i = 0; i < 4; i++) painel.obterBotaoPasso().doClick();
                igual(7, painel.obterCPU().lerPalavra(0x208), "relocação na carga funciona pela interface");
            });
        }
    }

    void testeVoltaAoFluxoDeArquivoUnico() throws Exception {
        try (var arquivos = new Arquivos()) {
            naInterface(() -> {
                var painel = new PainelSimulador(false);
                painel.carregarArquivosModulares(arquivos.lista());
                painel.carregarFonte(LEGADO);
                verdadeiro(TesteIntegracaoLigador.<JTextArea>campo(painel, "editor").isEditable(), "editor volta ao modo individual");
                painel.obterBotaoPasso().doClick();
                igual(3L, painel.obterCPU().obterRegistradores().obterA().obterValor(), "carregamento legado preservado");
                botao(painel, "Carregar / reiniciar").doClick();
                igual(0L, painel.obterCPU().obterRegistradores().obterPC().obterValor(), "não restaura módulos antigos");
            });
        }
    }

    void testeErroDeLigacaoNaoSubstituiProgramaAnterior() throws Exception {
        try (var arquivos = new Arquivos()) {
            naInterface(() -> {
                var painel = new PainelSimulador(false);
                painel.carregarFonte(LEGADO);
                var anterior = painel.obterCPU();
                painel.carregarArquivosModulares(List.of(arquivos.principal));
                verdadeiro(painel.obterEstado().contains("Erro:"), "referência externa ausente é informada");
                verdadeiro(anterior == painel.obterCPU(), "troca de CPU é atômica");
                igual(LEGADO, TesteIntegracaoLigador.<JTextArea>campo(painel, "editor").getText(), "fonte anterior preservado");
                TesteIntegracaoLigador.<JTextField>campo(painel, "enderecoCarga").setText("XYZ");
                painel.carregarArquivosModulares(arquivos.lista());
                verdadeiro(anterior == painel.obterCPU(), "endereço inválido também preserva sessão");
            });
        }
    }

    void testeBotaoExecutarUsaTemporizadorExistente() throws Exception {
        try (var arquivos = new Arquivos()) {
            CountDownLatch fim = new CountDownLatch(1);
            PainelSimulador[] painel = new PainelSimulador[1];
            javax.swing.Timer[] observador = new javax.swing.Timer[1];
            naInterface(() -> {
                painel[0] = new PainelSimulador(false);
                painel[0].carregarArquivosModulares(arquivos.lista());
                painel[0].obterBotaoExecutar().doClick();
                observador[0] = new javax.swing.Timer(20, e -> {
                    if (!painel[0].estaExecutando()) { ((javax.swing.Timer)e.getSource()).stop(); fim.countDown(); }
                });
                observador[0].start();
            });
            boolean terminou = fim.await(5, TimeUnit.SECONDS);
            naInterface(() -> {
                observador[0].stop();
                if (painel[0].estaExecutando()) painel[0].obterBotaoExecutar().doClick();
                verdadeiro(terminou, "execução terminou no prazo");
                igual("Concluído em STOP", painel[0].obterEstado(), "timer terminou normalmente");
                igual(7, painel[0].obterCPU().lerPalavra(8), "execução contínua do programa ligado");
            });
        }
    }
}

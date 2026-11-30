package testes;

import cpu.CPU;
import entrada.*;
import interfacegrafica.PainelSimulador;
import ligador.CarregadorRelocador;
import memoria.Memoria;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.*;
import java.util.List;
import static testes.Asserts.*;

/** Exercita a carga de arquivos prontos, sem depender do montador para gerar os casos. */
public final class TesteCargaPrograma {
    private static final String RELOCAVEL = """
        P 1 9 0
        T 0 C 03100007
        T 2 C 190002
        T 3 C 0F100008
        T 5 C 3F100009
        T 7 D 000005
        R 0 3 5 U 7 1
        R 3 3 5 U 8 1
        R 5 3 5 U 9 1
        E
        """;
    private static final String ABSOLUTO = """
        ENTRY 000100
        STOP 000109
        CODE 000100 03100107
        CODE 000102 190002
        CODE 000103 0F100108
        CODE 000105 3F100109
        WORD 000107 000005
        """;

    private static CPU executar(ImagemPrograma imagem, int base) {
        CPU cpu = imagem.criarCPU();
        igual(base, cpu.obterRegistradores().obterPC().obterValor(), "controle transferido à entrada");
        igual(0, cpu.lerPalavra(base + 8), "reserva inicializada com zero");
        for (int i = 0; i < 4; i++) { imagem.validarProximaInstrucao(cpu); cpu.executarPasso(); }
        verdadeiro(imagem.estaConcluido(cpu), "STOP ajustado corretamente");
        igual(7, cpu.lerPalavra(base + 8), "referências relocadas executam a soma");
        igual(7L, cpu.obterRegistradores().obterA().obterValor(), "imediato 2 não sofreu relocação");
        return cpu;
    }

    void testeArquivoAbsolutoPreservaEnderecos() throws Exception {
        Path arquivo = Files.createTempFile("carga-absoluta-", ".abs");
        try {
            Files.writeString(arquivo, "\uFEFF; programa absoluto\n" + ABSOLUTO);
            executar(new CarregadorPrograma().carregarArquivo(arquivo), 0x100);
        } finally { Files.deleteIfExists(arquivo); }
    }

    void testeArquivoRelocavelEmTresBasesSemSimbolosExternos() throws Exception {
        Path arquivo = Files.createTempFile("carga-relocavel-", ".rel");
        try {
            Files.writeString(arquivo, RELOCAVEL);
            for (int base : new int[]{0, 0x100, 0x80000}) {
                var imagem = new CarregadorRelocador().carregarArquivo(arquivo, base);
                CPU cpu = executar(imagem, base);
                igual(5, cpu.lerPalavra(base + 7), "dado absoluto permanece 5");
                executar(imagem, base); // Reinicializar não reutiliza a memória modificada.
            }
            igual(RELOCAVEL, Files.readString(arquivo), "carga não reescreve o arquivo");
        } finally { Files.deleteIfExists(arquivo); }
    }

    void testeIntegradorNaoRelocaProgramaAbsoluto() {
        var fonte = new IntegradorPrograma.Fonte(Path.of("pronto.abs"), ABSOLUTO);
        for (var modo : IntegradorPrograma.Relocacao.values())
            executar(IntegradorPrograma.carregar(List.of(fonte), 0x900, modo).imagem(), 0x100);
    }

    void testeProgramaAbsolutoNaoPodeSerLigadoAOutrosModulos() {
        var absoluto = new IntegradorPrograma.Fonte(Path.of("pronto.abs"), ABSOLUTO);
        var modulo = new IntegradorPrograma.Fonte(Path.of("outro.asm"), "DADOS START 0\nWORD 5\nEND");
        lanca(IllegalArgumentException.class, () -> IntegradorPrograma.carregar(List.of(absoluto, modulo), 0,
            IntegradorPrograma.Relocacao.NO_LIGADOR), "endereços definitivos não podem ser tratados como módulo");
    }

    void testeLimitesDeMemoriaNaCargaRelocavel() {
        var carregador = new CarregadorRelocador();
        int ultimaBase = Memoria.TAMANHO_PADRAO / 3 - 10;
        executar(carregador.analisar(RELOCAVEL, ultimaBase), ultimaBase);
        for (int base : new int[]{-1, ultimaBase + 1, Integer.MAX_VALUE})
            lanca(IllegalArgumentException.class, () -> carregador.analisar(RELOCAVEL, base), "carga e STOP devem caber na memória");
    }

    void testeRejeitaRelocacaoInvalidaAntesDaExecucao() {
        var carregador = new CarregadorRelocador();
        for (String fonte : new String[]{RELOCAVEL.replace("E\n", ""),
                RELOCAVEL.replace("R 0 3 5 U 7 1", "R 0 7 5 U 7 1"),
                RELOCAVEL.replace("R 0 3 5 U 7 1", "R 0 3 5 U FFFFF 1"),
                RELOCAVEL.replace("P 1 9 0", "P 1 9 8")})
            lanca(IllegalArgumentException.class, () -> carregador.analisar(fonte, 0x100), "arquivo malformado ou overflow deve falhar");
    }

    void testeInterfaceAbreRelocavelEReiniciaEmOutraBase() throws Exception {
        Path arquivo = Files.createTempFile("programa pronto ", ".rel");
        try {
            Files.writeString(arquivo, RELOCAVEL);
            SwingUtilities.invokeAndWait(() -> {
                var painel = new PainelSimulador(false);
                campo(painel, "enderecoCarga", JTextField.class).setText("100");
                painel.carregarArquivo(arquivo);
                igual(0x100L, painel.obterCPU().obterRegistradores().obterPC().obterValor(), "Abrir usa a base selecionada");
                verdadeiro(painel.obterEstado().contains("relocação na carga"), "programa pronto é apenas carregado");
                for (int i = 0; i < 4; i++) painel.executarPasso();
                igual(7, painel.obterCPU().lerPalavra(0x108), "execução pela interface");
                campo(painel, "enderecoCarga", JTextField.class).setText("200");
                botao(painel, "Carregar / reiniciar").doClick();
                igual(0x200L, painel.obterCPU().obterRegistradores().obterPC().obterValor(), "reinício aplica nova base");
                igual(0, painel.obterCPU().lerPalavra(0x208), "reinício limpa resultado");
                for (int i = 0; i < 4; i++) painel.executarPasso();
                igual(7, painel.obterCPU().lerPalavra(0x208), "execução após nova carga");
            });
        } finally { Files.deleteIfExists(arquivo); }
    }

    void testeInterfaceAbsolutoIgnoraBaseEReinicia() throws Exception {
        Path arquivo = Files.createTempFile("programa-absoluto-", ".abs");
        try {
            Files.writeString(arquivo, ABSOLUTO);
            SwingUtilities.invokeAndWait(() -> {
                var painel = new PainelSimulador(false);
                campo(painel, "enderecoCarga", JTextField.class).setText("XYZ");
                painel.carregarArquivo(arquivo);
                for (int i = 0; i < 4; i++) painel.executarPasso();
                igual(7, painel.obterCPU().lerPalavra(0x108), "base do formulário não altera absoluto");
                botao(painel, "Carregar / reiniciar").doClick();
                igual(0x100L, painel.obterCPU().obterRegistradores().obterPC().obterValor(), "entrada absoluta no reinício");
                igual(0, painel.obterCPU().lerPalavra(0x108), "reinício limpa memória");
                painel.carregarArquivosModulares(List.of(arquivo));
                falso(painel.obterEstado().startsWith("Erro:"), "seleção única também reconhece absoluto");
            });
        } finally { Files.deleteIfExists(arquivo); }
    }

    void testeInterfaceDetectaRelocavelPeloConteudo() throws Exception {
        Path arquivo = Files.createTempFile("programa-sem-extensao-", ".bin");
        try {
            Files.writeString(arquivo, "\uFEFF; comentário\n\n" + RELOCAVEL);
            SwingUtilities.invokeAndWait(() -> {
                var painel = new PainelSimulador(false);
                painel.carregarArquivo(arquivo);
                for (int i = 0; i < 4; i++) painel.executarPasso();
                igual(7, painel.obterCPU().lerPalavra(8), "cabeçalho reconhecido sem extensão");
            });
        } finally { Files.deleteIfExists(arquivo); }
    }

    void testeFalhaDeCargaPreservaProgramaAnterior() throws Exception {
        Path arquivo = Files.createTempFile("programa-invalido-", ".rel");
        try {
            Files.writeString(arquivo, RELOCAVEL.replace("R 0 3 5", "R 0 9 5"));
            SwingUtilities.invokeAndWait(() -> {
                var painel = new PainelSimulador(false);
                painel.carregarFonte(ABSOLUTO);
                CPU anterior = painel.obterCPU();
                painel.carregarArquivo(arquivo);
                verdadeiro(painel.obterEstado().startsWith("Erro:"), "falha informada");
                verdadeiro(anterior == painel.obterCPU(), "CPU anterior preservada");
                igual(ABSOLUTO, campo(painel, "editor", JTextArea.class).getText(), "editor preservado");
                painel.carregarArquivo(arquivo.resolveSibling("arquivo-inexistente.rel"));
                verdadeiro(anterior == painel.obterCPU(), "erro de leitura também preserva CPU");
                for (int i = 0; i < 4; i++) painel.executarPasso();
                igual(7, painel.obterCPU().lerPalavra(0x108), "programa anterior ainda executa");
            });
        } finally { Files.deleteIfExists(arquivo); }
    }

    private static <T> T campo(PainelSimulador painel, String nome, Class<T> tipo) {
        try {
            var campo = PainelSimulador.class.getDeclaredField(nome);
            campo.setAccessible(true);
            return tipo.cast(campo.get(painel));
        } catch (ReflectiveOperationException erro) { throw new AssertionError(erro); }
    }

    private static JButton botao(Container pai, String texto) {
        for (Component c : pai.getComponents()) {
            if (c instanceof JButton b && b.getText().equals(texto)) return b;
            if (c instanceof Container filho) { JButton b = botao(filho, texto); if (b != null) return b; }
        }
        return null;
    }
}

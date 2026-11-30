package interfacegrafica;

import cpu.*;
import cpu.instrucoes.Instrucao;
import entrada.*;
import memoria.Palavra;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import montador.Montador;
import montador.ProcessadorMacros;
import montador.ProgramaMontado;

/** Carrega código de máquina, executa o programa e permite inspecionar seu estado. */
public final class PainelSimulador extends JPanel {
    private final JTextArea editor = new JTextArea();
    private final JLabel estado = new JLabel("Pronto");
    private final JLabel proximaInstrucao = new JLabel(" ");
    private final JLabel condicao = new JLabel(" ");
    private final JTextField enderecoMemoria = new JTextField("000000", 8);
    private final JTextField enderecoCarga = new JTextField("000000", 8);
    private final JComboBox<IntegradorPrograma.Relocacao> relocacao = new JComboBox<>(IntegradorPrograma.Relocacao.values());
    private List<IntegradorPrograma.Fonte> fontesModulares = List.of();
    private final JButton botaoPasso = new JButton("Passo");
    private final JButton botaoExecutar = new JButton("Executar");
    private final Timer temporizadorExecucao = new Timer(10, evento -> executarLote());
    private static final int LIMITE_EXECUCAO = 100000;
    private int passosExecucao;
    private final DefaultTableModel modeloRegistradores = criarModeloTabela("Registrador", "Bits", "Hexadecimal", "Com sinal / bruto");
    private final DefaultTableModel modeloMemoria = criarModeloTabela("Endereço da palavra", "Hexadecimal", "Com sinal");
    private ImagemPrograma imagem;
    private CPU maquina;
    private int inicioMemoria;
    private boolean falhou;

    private static DefaultTableModel criarModeloTabela(String... colunas) {
        return new DefaultTableModel(colunas, 0) {
            @Override public boolean isCellEditable(int linha, int coluna) { return false; }
        };
    }

    private static JScrollPane criarTabelaComRolagem(DefaultTableModel modelo) {
        JTable tabela = new JTable(modelo);
        tabela.setRowHeight(24);
        JScrollPane rolagem = new JScrollPane(tabela);
        rolagem.setColumnHeaderView(tabela.getTableHeader());
        return rolagem;
    }

    public PainelSimulador() {
        this(true);
    }

    public PainelSimulador(boolean carregarExemplo) {
        super(new BorderLayout(8, 8));
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        editor.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));

        JButton abrir = new JButton("Abrir");
        abrir.setToolTipText("Abra um fonte .asm, um programa absoluto .abs/.sic ou um programa relocável .rel");
        JButton abrirModulos = new JButton("Abrir módulos");
        abrirModulos.setToolTipText("Selecione os arquivos .asm/.obj com Ctrl, ou um programa .rel já ligado");
        JButton carregar = new JButton("Carregar / reiniciar");
        JButton visualizar = new JButton("Visualizar");
        JPanel barraFerramentas = new JPanel(new FlowLayout(FlowLayout.LEFT));
        barraFerramentas.add(abrir);
        barraFerramentas.add(abrirModulos);
        barraFerramentas.add(carregar);
        barraFerramentas.add(botaoPasso);
        barraFerramentas.add(botaoExecutar);

        JPanel cabecalho = new JPanel(new BorderLayout());
        cabecalho.add(barraFerramentas, BorderLayout.NORTH);
        JPanel barraLigacao = new JPanel(new FlowLayout(FlowLayout.LEFT));
        barraLigacao.add(new JLabel("Carga dos módulos (hex):"));
        barraLigacao.add(enderecoCarga);
        barraLigacao.add(new JLabel("Relocação:"));
        barraLigacao.add(relocacao);
        cabecalho.add(barraLigacao, BorderLayout.CENTER);
        cabecalho.add(estado, BorderLayout.SOUTH);
        add(cabecalho, BorderLayout.NORTH);

        JScrollPane painelFonte = new JScrollPane(editor);
        painelFonte.setBorder(BorderFactory.createTitledBorder("Fonte / módulos carregados"));

        JPanel painelEstado = new JPanel(new BorderLayout(5, 5));
        JScrollPane visaoRegistradores = criarTabelaComRolagem(modeloRegistradores);
        visaoRegistradores.setPreferredSize(new Dimension(450, 250));
        painelEstado.add(visaoRegistradores, BorderLayout.NORTH);

        JPanel visaoMemoria = new JPanel(new BorderLayout());
        JPanel barraEndereco = new JPanel(new FlowLayout(FlowLayout.LEFT));
        barraEndereco.add(new JLabel("Endereço de memória (hexadecimal):"));
        barraEndereco.add(enderecoMemoria);
        barraEndereco.add(visualizar);
        visaoMemoria.add(barraEndereco, BorderLayout.NORTH);
        visaoMemoria.add(criarTabelaComRolagem(modeloMemoria), BorderLayout.CENTER);
        painelEstado.add(visaoMemoria, BorderLayout.CENTER);

        JSplitPane divisor = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, painelFonte, painelEstado);
        divisor.setDividerLocation(510);
        divisor.setResizeWeight(0.5);
        add(divisor, BorderLayout.CENTER);

        JPanel rodape = new JPanel(new GridLayout(2, 1, 0, 5));
        rodape.add(proximaInstrucao);
        rodape.add(condicao);
        add(rodape, BorderLayout.SOUTH);

        carregar.addActionListener(evento -> {
            if (fontesModulares.isEmpty()) carregarFonte(editor.getText());
            else carregarModulos(fontesModulares);
        });
        abrirModulos.addActionListener(evento -> {
            if (temporizadorExecucao.isRunning()) {
                temporizadorExecucao.stop();
                estado.setText("Pausado");
            }
            if (maquina != null) atualizar();
            JFileChooser seletor = new JFileChooser();
            seletor.setDialogTitle("Selecione os módulos do programa (Ctrl para selecionar vários)");
            seletor.setMultiSelectionEnabled(true);
            if (seletor.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
                carregarArquivosModulares(java.util.Arrays.stream(seletor.getSelectedFiles()).map(java.io.File::toPath).toList());
        });
        botaoPasso.addActionListener(evento -> executarPasso());
        botaoExecutar.addActionListener(evento -> {
            if (temporizadorExecucao.isRunning()) {
                temporizadorExecucao.stop();
                estado.setText("Pausado");
                atualizar();
            } else {
                executarTudo();
            }
        });

        abrir.addActionListener(evento -> {
            if (temporizadorExecucao.isRunning()) {
                temporizadorExecucao.stop();
                estado.setText("Pausado");
                atualizar();
            }
            JFileChooser seletor = new JFileChooser();
            if (seletor.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                carregarArquivo(seletor.getSelectedFile().toPath());
            }
        });

        visualizar.addActionListener(evento -> {
            try {
                int endereco = CarregadorPrograma.endereco(enderecoMemoria.getText().trim());
                maquina.validarEndereco(endereco);
                inicioMemoria = endereco;
                atualizar();
            } catch (Exception erro) {
                estado.setText("Erro: " + erro.getMessage());
            }
        });

        if (!carregarExemplo) {
            botaoPasso.setEnabled(false);
            botaoExecutar.setEnabled(false);
            return;
        }
        try {
            carregarFonte(lerExemploInicial());
        } catch (Exception erro) {
            estado.setText("Erro: " + erro.getMessage());
            botaoPasso.setEnabled(false);
            botaoExecutar.setEnabled(false);
        }
    }

    private String lerExemploInicial() throws java.io.IOException {
        try (var fluxo = getClass().getResourceAsStream("/exemplo.asm")) {
            if (fluxo != null) return new String(fluxo.readAllBytes(), StandardCharsets.UTF_8);
        }
        java.nio.file.Path arquivo = java.nio.file.Path.of("exemplo.asm");
        if (java.nio.file.Files.isRegularFile(arquivo))
            return java.nio.file.Files.readString(arquivo, StandardCharsets.UTF_8);
        throw new java.io.IOException(
            "exemplo.asm não encontrado no classpath nem no diretório atual: "
                + java.nio.file.Path.of("").toAbsolutePath());
    }

    /** Entrada do botão Abrir; programas já ligados não passam pelo montador. */
    public void carregarArquivo(Path arquivo) {
        temporizadorExecucao.stop();
        try {
            String texto = Files.readString(arquivo, StandardCharsets.UTF_8);
            String nome = arquivo.getFileName().toString().toLowerCase(Locale.ROOT);
            if (nome.endsWith(".rel") || nome.endsWith(".obj")
                || primeiraLinhaCodigo(texto).matches("(?i)[HP]\\s+.*")) {
                carregarModulos(List.of(new IntegradorPrograma.Fonte(arquivo.toAbsolutePath().normalize(), texto)));
            } else {
                carregarFonte(texto);
            }
        } catch (Exception erro) { erroModular(erro); }
    }

    public void carregarFonte(String fonte) {
        temporizadorExecucao.stop();
        try {
            // Formato hex do carregador legado ou assembly, montado em dois passos.
            boolean fonteAssembly = !ehComandoCarregador(fonte);
            ImagemPrograma imagemCarregada = !fonteAssembly
                ? new CarregadorPrograma().analisar(fonte)
                : montarAssembly(fonte);
            CPU maquinaCarregada = imagemCarregada.criarCPU();
            imagem = imagemCarregada;
            maquina = maquinaCarregada;
            falhou = false;
            inicioMemoria = 0;
            fontesModulares = List.of();
            editor.setEditable(true);
            editor.setToolTipText(null);
            editor.setText(fonte);
            editor.setCaretPosition(0);
            estado.setText(fonteAssembly
                ? "Carregado; MASMAPRG.ASM gerado em " + java.nio.file.Path.of("MASMAPRG.ASM").toAbsolutePath()
                : "Carregado");
            atualizar();
        } catch (Exception erro) {
            estado.setText("Erro: " + erro.getMessage());
            if (maquina != null) atualizar();
        }
    }

    /** Mesmo fluxo usado pelo botão Abrir módulos; instala a CPU somente após validar tudo. */
    public void carregarArquivosModulares(List<Path> arquivos) {
        temporizadorExecucao.stop();
        try {
            // Um executável absoluto usa seus próprios endereços, independentemente da base do formulário.
            if (arquivos.size() == 1) {
                String texto = Files.readString(arquivos.get(0), StandardCharsets.UTF_8);
                if (ehComandoCarregador(texto)) { carregarFonte(texto); return; }
            }
            int carga = CarregadorPrograma.endereco(enderecoCarga.getText().trim());
            instalarModulos(IntegradorPrograma.carregarArquivos(arquivos, carga,
                (IntegradorPrograma.Relocacao) relocacao.getSelectedItem()), carga);
        } catch (Exception erro) { erroModular(erro); }
    }

    private void carregarModulos(List<IntegradorPrograma.Fonte> fontes) {
        temporizadorExecucao.stop();
        try {
            int carga = CarregadorPrograma.endereco(enderecoCarga.getText().trim());
            instalarModulos(IntegradorPrograma.carregar(fontes, carga,
                (IntegradorPrograma.Relocacao) relocacao.getSelectedItem()), carga);
        } catch (Exception erro) { erroModular(erro); }
    }

    private void instalarModulos(IntegradorPrograma.Resultado resultado, int carga) {
        CPU novaMaquina = resultado.imagem().criarCPU();
        imagem = resultado.imagem();
        maquina = novaMaquina;
        fontesModulares = resultado.fontes();
        falhou = false;
        inicioMemoria = carga;
        StringBuilder visualizacao = new StringBuilder();
        for (IntegradorPrograma.Fonte fonte : fontesModulares)
            visualizacao.append("; --- ").append(fonte.arquivo().getFileName()).append(" ---\n").append(fonte.texto()).append("\n\n");
        editor.setText(visualizacao.toString());
        editor.setCaretPosition(0);
        editor.setEditable(false);
        editor.setToolTipText("Visualização dos módulos. Para alterar os fontes, edite os arquivos e use Abrir módulos novamente.");
        boolean jaLigado = fontesModulares.size() == 1
            && primeiraLinhaCodigo(fontesModulares.get(0).texto()).matches("(?i)P\\s+.*");
        estado.setText(jaLigado
            ? "Programa relocável carregado em %06X; relocação na carga".formatted(carga)
            : "Programa ligado e carregado em %06X; relocação %s".formatted(carga,
                relocacao.getSelectedItem().toString().toLowerCase(Locale.ROOT)));
        atualizar();
    }

    private static String primeiraLinhaCodigo(String fonte) {
        return fonte.replace("\uFEFF", "").lines()
            .map(linha -> linha.split(";", 2)[0].trim()).filter(linha -> !linha.isEmpty())
            .findFirst().orElse("");
    }

    private void erroModular(Exception erro) {
        estado.setText("Erro: " + erro.getMessage());
        if (maquina != null) atualizar();
    }

    /** Verifica se a primeira linha de código tem um comando do carregador hex (ENTRY, STOP, CODE, WORD). */
    private static boolean ehComandoCarregador(String fonte) {
        // Lança a mensagem amigável do próprio carregador quando não há nenhuma linha de código.
        String[] linhas = fonte.replace("\uFEFF", "").split("\\R");
        for (String bruta : linhas) {
            String linha = bruta.split(";", 2)[0].trim();
            if (linha.isEmpty()) continue;
            String comando = linha.split("\\s+")[0].toUpperCase(Locale.ROOT);
            return comando.equals("ENTRY") || comando.equals("STOP")
                || comando.equals("CODE") || comando.equals("WORD");
        }
        return true;
    }

    /** Monta o fonte assembly; em caso de erros, lança um relatório completo na mensagem do painel. */
    private static ImagemPrograma montarAssembly(String fonte) {
        String fonteExpandido = ProcessadorMacros.processar(fonte);
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of("MASMAPRG.ASM"),
                fonteExpandido, StandardCharsets.UTF_8);
        } catch (java.io.IOException erro) {
            throw new IllegalStateException("Não foi possível gerar MASMAPRG.ASM: " + erro.getMessage(), erro);
        }
        ProgramaMontado montado = Montador.montar(fonteExpandido);
        if (!montado.validada()) throw new IllegalArgumentException(relatorioErros(montado));
        List<ImagemPrograma.Entrada> entradas = new ArrayList<>();
        for (ProgramaMontado.Entrada entrada : montado.entradas())
            entradas.add(new ImagemPrograma.Entrada(entrada.endereco(), entrada.dados(), entrada.executavel()));
        return new ImagemPrograma(montado.enderecoEntrada(), montado.enderecoParada(), entradas);
    }

    /** Constrói o relatório de montagem: erros, código gerado por linha e tabela de símbolos. */
    private static String relatorioErros(ProgramaMontado montado) {
        StringBuilder relatorio = new StringBuilder("Falha na montagem:");
        for (ProgramaMontado.ErroMontagem erro : montado.erros())
            relatorio.append(String.format("%nLinha %d: %s", erro.linha(), erro.mensagem()));
        for (String aviso : montado.avisos())
            relatorio.append(String.format("%nAviso: %s", aviso));
        if (!montado.listagem().isEmpty()) {
            relatorio.append("\n\nListagem:");
            for (ProgramaMontado.LinhaListagem linha : montado.listagem())
                relatorio.append(String.format("%n%5d  %6s  %-12s  %s", linha.numero(),
                    linha.endereco() >= 0 ? String.format("%06X", linha.endereco()) : "", linha.codigo(), linha.fonte()));
        }
        if (!montado.tabelaSimbolos().isEmpty()) {
            relatorio.append("\n\nTabela de símbolos:");
            for (ProgramaMontado.Simbolo simbolo : montado.tabelaSimbolos())
                relatorio.append(String.format("%n%-8s %06X", simbolo.nome(), simbolo.endereco()));
        }
        return relatorio.toString();
    }

    public void executarPasso() {
        if (temporizadorExecucao.isRunning() || !podeExecutar()) return;
        executarInstrucao();
        atualizar();
    }

    private boolean podeExecutar() {
        return maquina != null && !falhou && !imagem.estaConcluido(maquina);
    }

    private void executarInstrucao() {
        try {
            imagem.validarProximaInstrucao(maquina);
            Instrucao instrucao = maquina.executarPasso();
            estado.setText(imagem.estaConcluido(maquina)
                ? "Concluído em STOP"
                : "Executada " + instrucao.codigoOperacao());
        } catch (Exception erro) {
            falhou = true;
            estado.setText("Erro: " + erro.getMessage());
        }
    }

    public void executarTudo() {
        if (temporizadorExecucao.isRunning() || !podeExecutar()) return;
        passosExecucao = 0;
        estado.setText("Em execução");
        temporizadorExecucao.start();
        atualizar();
    }

    private void executarLote() {
        // Lotes limitados mantêm a interface responsiva durante a execução contínua.
        for (int indice = 0; indice < 100 && podeExecutar(); indice++) {
            if (passosExecucao >= LIMITE_EXECUCAO) {
                temporizadorExecucao.stop();
                estado.setText("Pausado: limite de 100000 instruções atingido. Verifique se há um laço infinito.");
                break;
            }
            executarInstrucao();
            passosExecucao++;
        }
        if (!podeExecutar()) temporizadorExecucao.stop();
        atualizar();
    }

    private void atualizar() {
        modeloRegistradores.setRowCount(0);
        for (Registrador registrador : maquina.obterRegistradores().todos()) {
            modeloRegistradores.addRow(new Object[]{registrador.obterIdentificador(), registrador.obterLarguraBits(),
                String.format("%0" + registrador.obterLarguraBits() / 4 + "X", registrador.obterValor()),
                registrador.obterLarguraBits() == 24 ? Palavra.comSinal(registrador.obterValor()) : registrador.obterValor()});
        }

        modeloMemoria.setRowCount(0);
        enderecoMemoria.setText(String.format("%06X", inicioMemoria));
        for (int endereco = inicioMemoria; endereco < inicioMemoria + 32; endereco++) {
            if (maquina.enderecoEmBytes(endereco) > maquina.obterMemoria().obterTamanho() - 3) break;
            int valor = maquina.lerPalavra(endereco);
            modeloMemoria.addRow(new Object[]{String.format("%06X", endereco),
                String.format("%06X", valor), Palavra.comSinal(valor)});
        }

        if (imagem.estaConcluido(maquina)) {
            proximaInstrucao.setText("Próxima: STOP");
        } else {
            try {
                Instrucao instrucao = maquina.consultarInstrucao();
                proximaInstrucao.setText(String.format("Próxima: %06X  %s  %s  formato %d  %s",
                    instrucao.endereco(), instrucao.hexadecimal(), instrucao.codigoOperacao(), instrucao.formato(), instrucao.indicadores()));
            } catch (Exception erro) {
                proximaInstrucao.setText("Próxima: " + erro.getMessage());
            }
        }

        String codigoCondicao;
        try {
            codigoCondicao = maquina.obterRegistradores().obterSW().obterCodigoCondicao().name();
        } catch (IllegalStateException erro) {
            codigoCondicao = "RESERVADO";
        }
        condicao.setText("CC: " + codigoCondicao + "   |   Ciclos: " + maquina.obterCiclos());
        botaoPasso.setEnabled(podeExecutar() && !temporizadorExecucao.isRunning());
        botaoExecutar.setText(temporizadorExecucao.isRunning() ? "Pausar" : "Executar");
        botaoExecutar.setEnabled(podeExecutar());
    }

    public CPU obterCPU() { return maquina; }
    public JButton obterBotaoPasso() { return botaoPasso; }
    public JButton obterBotaoExecutar() { return botaoExecutar; }
    public boolean estaExecutando() { return temporizadorExecucao.isRunning(); }
    public String obterEstado() { return estado.getText(); }
}

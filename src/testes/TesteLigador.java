package testes;

import cpu.CPU;
import entrada.*;
import ligador.*;
import montador.*;
import java.nio.file.*;
import java.util.*;
import static ligador.ModuloObjeto.*;
import static testes.Asserts.*;

/** Executável independente: mantém o executor de testes anterior sem modificações. */
public final class TesteLigador {
    private static final String PRINCIPAL = """
        PRINCIPAL START 0
        VALOR INTUSE
        RESULTADO INTUSE
        INICIO +LDA VALOR
               ADD #2
               +STA RESULTADO
               +J STOP
               END INICIO
        """;
    private static final String DADOS = """
        DADOS START 0
              INTDEF VALOR
              INTDEF RESULTADO
        VALOR WORD 5
        RESULTADO RESW 1
              END
        """;

    private static List<ModuloObjeto> modulos() {
        return List.of(MontadorModular.montar("PRINCIPAL", PRINCIPAL), MontadorModular.montar("DADOS", DADOS));
    }
    private static CPU executar(ImagemPrograma imagem) {
        CPU cpu = imagem.criarCPU();
        int passos = 0;
        while (!imagem.estaConcluido(cpu)) {
            verdadeiro(passos++ < 30, "programa deve terminar");
            imagem.validarProximaInstrucao(cpu);
            cpu.executarPasso();
        }
        return cpu;
    }
    private static String bytes(ProgramaLigado programa, int endereco) {
        return HexFormat.of().formatHex(programa.trechos().stream().filter(t -> t.endereco() == endereco).findFirst().orElseThrow().dados());
    }

    void testeMontagemLigacaoCargaEExecucaoAbsoluta() {
        String fonte = Ligador.ligarAbsoluto(modulos(), 0x100);
        CPU cpu = executar(new CarregadorPrograma().analisar(fonte));
        igual(7, cpu.lerPalavra(0x108), "resultado externo recebeu 5+2");
        igual(0x109L, cpu.obterRegistradores().obterPC().obterValor(), "STOP global");
        verdadeiro(fonte.contains("CODE 000100 03100107"), "referência externa de 20 bits relocada");
    }

    void testeRelocacaoAdiadaEmTresEnderecos() {
        ProgramaLigado ligado = Ligador.ligar(modulos());
        igual(3, ligado.relocacoes().size(), "LDA, STA e J dependem da carga; ADD imediato não");
        String persistido = FormatoObjeto.escreverRelocavel(ligado);
        for (int base : new int[] {0, 0x100, 0x80000}) {
            ProgramaLigado lido = FormatoObjeto.lerRelocavel(persistido);
            CPU cpu = executar(new CarregadorRelocador().carregar(lido, base));
            igual(7, cpu.lerPalavra(base + 8), "carga tardia mantém execução");
            igual(Ligador.ligarAbsoluto(modulos(), base), lido.fonteAbsoluto(base), "dois modos geram bytes idênticos");
        }
        igual(persistido, FormatoObjeto.escreverRelocavel(ligado), "relocar não modifica a imagem original");
    }

    void testeTabelaGlobalEReferenciasAvante() {
        ProgramaLigado p = Ligador.ligar(modulos());
        igual(new Ligador.Endereco(7, 1), p.simbolos().get("VALOR"), "símbolo de módulo posterior");
        igual(new Ligador.Endereco(8, 1), p.simbolos().get("RESULTADO"), "reserva posicionada");
        igual(9, p.tamanho(), "reservas contam no comprimento");
    }

    void testeOrdemDosModulosEPontoEntrada() {
        List<ModuloObjeto> m = modulos();
        ProgramaLigado p = Ligador.ligar(List.of(m.get(1), m.get(0)));
        igual(2, p.entrada(), "entrada do principal deslocada após dados");
        CPU cpu = executar(new CarregadorRelocador().carregar(p, 0x200));
        igual(7, cpu.lerPalavra(0x201), "mesmo programa com ordem invertida");
    }

    void testeRoundTripDeModulos() {
        List<ModuloObjeto> copias = modulos().stream().map(FormatoObjeto::escreverModulo).map(FormatoObjeto::lerModulo).toList();
        igual(Ligador.ligarAbsoluto(modulos(), 0x300), Ligador.ligarAbsoluto(copias, 0x300), "arquivo objeto conserva todas as tabelas");
    }

    void testeExpressoesExternasComSinaisEConstantes() {
        ModuloObjeto a = MontadorModular.montar("UM", """
            DEST INTUSE
            ORIG INTUSE
            INICIO +LDA #DEST-ORIG+2
                   +J STOP
                   END INICIO
            """);
        ModuloObjeto b = MontadorModular.montar("DOIS", """
            INTDEF ORIG,DEST
            ORIG RESW 1
            DEST RESW 1
            END
            """);
        ProgramaLigado p = Ligador.ligar(List.of(a,b));
        igual("01100003", bytes(p,0), "diferença cancela a base de carga");
        CPU cpu = executar(new CarregadorRelocador().carregar(p,0x500));
        igual(3L,cpu.obterRegistradores().obterA().obterValor(), "expressão externa resolvida");
    }

    void testeParcelaNegativaNaoSofreOverflowIntermediario() {
        ModuloObjeto a = MontadorModular.montar("UM", "ALVO INTUSE\nINICIO +LDA #ALVO-2\n +J STOP\n END INICIO");
        ModuloObjeto b = MontadorModular.montar("DOIS", "INTDEF ALVO\nALVO RESW 1\nEND");
        CPU cpu = executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a,b)),0x80000));
        igual(0x80002L,cpu.obterRegistradores().obterA().obterValor(), "somar apenas após resolver todos os termos");
    }

    void testeSimboloAbsolutoNaoRecebeBase() {
        ModuloObjeto a = MontadorModular.montar("UM", "CONST INTUSE\nINICIO +LDA #CONST\n +J STOP\n END INICIO");
        ModuloObjeto b = MontadorModular.montar("DOIS", "CONST EQU 2A\nINTDEF CONST\nRESW 1\nEND");
        ProgramaLigado p = Ligador.ligar(List.of(a,b));
        igual(new Ligador.Endereco(0x2A,0),p.simbolos().get("CONST"),"atributo absoluto");
        igual(0x2AL,executar(new CarregadorRelocador().carregar(p,0x700)).obterRegistradores().obterA().obterValor(),"constante intacta");
    }

    void testeWordComPonteiroRelocavel() {
        ModuloObjeto a = MontadorModular.montar("UM", "ALVO INTUSE\nINICIO +LDA PTR\n +J STOP\nPTR WORD ALVO\nEND INICIO");
        ModuloObjeto b = MontadorModular.montar("DOIS", "INTDEF ALVO\nALVO WORD A\nEND");
        CPU cpu = executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a,b)),0x600));
        igual(0x605L,cpu.obterRegistradores().obterA().obterValor(),"endereço armazenado em WORD é relocável");
    }

    void testeEscopoLocalPermiteRotulosIguais() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO +J STOP\nLOCAL WORD 1\nEND INICIO");
        ModuloObjeto b=MontadorModular.montar("DOIS","LOCAL WORD 2\nEND");
        ProgramaLigado p=Ligador.ligar(List.of(a,b));
        falso(p.simbolos().containsKey("LOCAL"),"local não exportado");
        executar(new CarregadorRelocador().carregar(p,0x100));
    }

    void testeSimboloPrivadoNaoResolveUsoExterno() {
        ModuloObjeto a=MontadorModular.montar("UM","LOCAL INTUSE\nINICIO +LDA LOCAL\nEND INICIO");
        ModuloObjeto b=MontadorModular.montar("DOIS","LOCAL WORD 2\nEND");
        lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(a,b)),"falta INTDEF");
    }

    void testeOrigemNaoZeroNormalizada() {
        ModuloObjeto a=MontadorModular.montar("UM","UM START 100\nINICIO +LDA ITEM\n +J STOP\nITEM WORD 9\nEND INICIO");
        igual(5,a.tamanho(),"START não vira espaço reservado antes da seção");
        igual(0,a.entrada().intValue(),"entrada relativa");
        igual(9L,executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a)),0x300)).obterRegistradores().obterA().obterValor(),"origem anterior não é somada novamente");
    }

    void testeEquRelativoPreservaRelocabilidade() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO +LDA #ALIAS\n +J STOP\nITEM RESW 1\nALIAS EQU ITEM\nINTDEF ALIAS\nEND INICIO");
        ProgramaLigado p=Ligador.ligar(List.of(a));
        igual(new Ligador.Endereco(4,1),p.simbolos().get("ALIAS"),"EQU de endereço herda atributo relativo");
        igual(0x104L,executar(new CarregadorRelocador().carregar(p,0x100)).obterRegistradores().obterA().obterValor(),"endereço imediato também é relocável");
    }

    void testePcRelativoNaoRecebeBaseDuasVezes() {
        ModuloObjeto a=MontadorModular.montar("UM","ORG 1000\nINICIO LDA ITEM\n +J STOP\nITEM WORD B\nEND INICIO");
        ProgramaLigado p=Ligador.ligar(List.of(a));
        igual("032002",bytes(p,0x1000),"deslocamento local do PC");
        igual(11L,executar(new CarregadorRelocador().carregar(p,0x200)).obterRegistradores().obterA().obterValor(),"PC relativo continua correto");
    }

    void testeBaseRelativaEInicializacaoDeB() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO +LDB #ITEM\nBASE ITEM\nLDA ITEM\n +J STOP\nORG 3000\nITEM WORD C\nEND INICIO");
        ProgramaLigado p=Ligador.ligar(List.of(a));
        igual("034000",bytes(p,2),"deslocamento base zero");
        igual(12L,executar(new CarregadorRelocador().carregar(p,0x100)).obterRegistradores().obterA().obterValor(),"B recebe endereço relocável");
    }

    void testeIndexacaoPreservaFlags() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO LDX #1\n +LDA ARRAY,X\n +J STOP\nARRAY WORD 1\n WORD 2\nEND INICIO");
        ProgramaLigado p=Ligador.ligar(List.of(a));
        String fonte=p.fonteAbsoluto(0x100);
        verdadeiro(fonte.contains("CODE 000101 03900105"),"nibble x/e preservado");
        igual(2L,executar(new CarregadorPrograma().analisar(fonte)).obterRegistradores().obterA().obterValor(),"indexação após carga");
    }

    void testeImediatoNumericoEFormato2NaoRelocam() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO LDA #A\nCLEAR X\n +J STOP\nEND INICIO");
        ProgramaLigado p=Ligador.ligar(List.of(a));
        igual("01000a",bytes(p,0),"constante");
        igual("b410",bytes(p,1),"registrador");
        igual(1,p.relocacoes().size(),"somente salto");
    }

    void testeMacrosAntesDaMontagemModular() {
        ModuloObjeto a=MontadorModular.montar("UM","M MACRO &N\nLDA #&N\nMEND\nINICIO M 4\n +J STOP\nEND INICIO");
        igual(4L,executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a)),0x100)).obterRegistradores().obterA().obterValor(),"macro expandida");
    }

    void testeGLOBExternDoCapitulo10() {
        ModuloObjeto a=MontadorModular.montar("UM","EXTERN VAL\nINICIO +LDA VAL\n +J STOP\nEND INICIO");
        ModuloObjeto b=MontadorModular.montar("DOIS","GLOB VAL\nVAL WORD 7\nEND");
        igual(7L,executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a,b)),0x100)).obterRegistradores().obterA().obterValor(),"aliases de diretivas");
    }

    void testeReservasELacunasContamNoTamanho() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO +J STOP\nRESB 4\nORG 10\nRESW 2\nEND INICIO");
        igual(0x12,a.tamanho(),"inclui RESB arredondado e ORG");
        ProgramaLigado p=Ligador.ligar(List.of(a,MontadorModular.montar("DOIS","VAL WORD 5\nEND")));
        igual(new Ligador.Endereco(0x12,1),p.simbolos().get("DOIS"),"próxima seção após reserva");
    }

    void testeOverflowFormato3RejeitadoSemTruncar() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO LDA ITEM\n +J STOP\nITEM WORD 5\nEND INICIO");
        ProgramaLigado p=Ligador.ligar(List.of(a));
        lanca(IllegalArgumentException.class,()->p.fonteAbsoluto(0x1000),"12 bits insuficientes; use formato 4");
    }

    void testeDuplicacaoDeGlobaisEModulos() {
        List<ModuloObjeto> m=modulos();
        lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(m.get(0),m.get(1),m.get(1))),"módulo duplicado");
        ModuloObjeto outro=MontadorModular.montar("OUTRO",DADOS.replace("DADOS START","OUTRO START"));
        lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(m.get(0),m.get(1),outro)),"global duplicado");
    }

    void testeEntradasAusentesOuMultiplas() {
        lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(modulos().get(1))),"sem principal");
        ModuloObjeto outro=MontadorModular.montar("OUTRO","INICIO +J STOP\nEND INICIO");
        lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(modulos().get(0),outro)),"dois principais");
        lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of()),"lista vazia");
    }

    void testeErroEntradaEmDados() {
        ModuloObjeto m=MontadorModular.montar("UM","VAL WORD 1\nEND VAL");
        lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(m)),"entrada executável obrigatória");
    }

    void testeErrosDeDeclaracoesModulares() {
        for(String fonte:List.of("INTDEF AUSENTE\nINICIO LDA #1\nEND INICIO", "X INTUSE\nX WORD 1\nEND", "INICIO LDA NAOEXISTE\nEND INICIO", "INICIO LDA #1", "X INTUSE 2\nEND", "INTDEF\nEND"))
            lanca(IllegalArgumentException.class,()->MontadorModular.montar("UM",fonte),"declaração inválida: "+fonte);
    }

    void testeSobreposicaoIncluiReservas() {
        lanca(IllegalArgumentException.class,()->MontadorModular.montar("UM","INICIO LDA #1\nRESW 3\nORG 2\nWORD 1\nEND INICIO"),"reserva sobreposta");
        lanca(IllegalArgumentException.class,()->MontadorModular.montar("UM","START 100\nORG 0\nINICIO LDA #1\nEND INICIO"),"antes da origem");
    }

    void testeCamposInvalidosOuSobrepostos() {
        for(String registros:List.of("M 1 3 5 U +UM", "M 0 7 5 U +UM", "M 0 3 0 U +UM", "M 0 3 5 U +UM\nM 0 4 2 U +UM")) {
            ModuloObjeto m=FormatoObjeto.lerModulo("H 1 UM 2\nT 0 C 01100000\n"+registros+"\nE 0");
            lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(m)),"campo inválido");
        }
    }

    void testeDadosInvalidosDoObjeto() {
        for(String texto:List.of("", "H 2 UM 1\nE", "H 1 UM 1", "T 0 C 010001\nE 0", "H 1 UM 1\nZ 0\nE", "H 1 UM 1\nT 0 Q 00\nE", "H 1 UM 1\nE\nE"))
            lanca(IllegalArgumentException.class,()->FormatoObjeto.lerModulo(texto),"objeto inválido");
        for(String texto:List.of("P 2 1 0\nE", "P 1 1 0\nT 0 C 010001", "P 1 1 0\nT 0 C 010001\nR 0 3 0 U 0 1\nE", "P 1 1 0\nT 0 C 010001\nE\nE"))
            lanca(IllegalArgumentException.class,()->FormatoObjeto.lerRelocavel(texto),"relocável inválido");
    }

    void testeTrechoForaDaSecaoESobreposicao() {
        for(String texto:List.of("H 1 UM 1\nT 0 C 01100000\nE 0", "H 1 UM 2\nT 0 C 010001\nT 0 D 000000\nE 0", "H 1 UM 0\nE")) {
            ModuloObjeto m=FormatoObjeto.lerModulo(texto);
            lanca(IllegalArgumentException.class,()->Ligador.ligar(List.of(m)),"layout inválido");
        }
    }

    void testeCargaForaDaMemoria() {
        ProgramaLigado p=Ligador.ligar(modulos());
        lanca(IllegalArgumentException.class,()->p.fonteAbsoluto(-1),"carga negativa");
        lanca(IllegalArgumentException.class,()->p.fonteAbsoluto(0xFFFF8),"STOP fora da memória");
    }

    void testeCoeficientesNegativosEMaioresQueUm() {
        for(String termos:List.of("=200 -UM", "=0 +UM +UM")) {
            ModuloObjeto m=FormatoObjeto.lerModulo("H 1 UM 2\nT 0 C 01100000\nM 0 3 5 U "+termos+"\nE 0");
            ProgramaLigado p=FormatoObjeto.lerRelocavel(FormatoObjeto.escreverRelocavel(Ligador.ligar(List.of(m))));
            String fonte=p.fonteAbsoluto(0x100);
            verdadeiro(fonte.contains(termos.startsWith("=200")?"01100100":"01100200"),"coeficiente preservado");
        }
    }

    void testeCampoPcRelativoExternoComSinal() {
        ModuloObjeto m=FormatoObjeto.lerModulo("H 1 UM 1\nT 0 C 032fff\nM 0 3 3 S +ALVO -UM\nE 0");
        ModuloObjeto d=FormatoObjeto.lerModulo("H 1 DOIS 1\nD ALVO R 0\nT 0 D 00000a\nE");
        ProgramaLigado p=Ligador.ligar(List.of(m,d));
        igual(0,p.relocacoes().size(),"PC relativo externo resolvido e independente da carga");
        CPU cpu=new CarregadorRelocador().carregar(p,0x400).criarCPU();
        cpu.executarPasso();
        igual(10L,cpu.obterRegistradores().obterA().obterValor(),"referência relativa ao PC correta");
    }

    void testeBytesESaidasImutaveis() {
        List<ModuloObjeto> m=modulos();
        byte[] copia=m.get(0).trechos().get(0).dados(); copia[0]=0;
        igual("03100000",HexFormat.of().formatHex(m.get(0).trechos().get(0).dados()),"cópia defensiva");
        ProgramaLigado p=Ligador.ligar(m);
        lanca(UnsupportedOperationException.class,()->p.trechos().clear(),"lista imutável");
        lanca(UnsupportedOperationException.class,()->p.simbolos().clear(),"tabela imutável");
    }

    void testeCliCompletaEPreservacaoEmErro() throws Exception {
        Path pasta=Files.createTempDirectory("ligador-cli-");
        try {
            Path a=pasta.resolve("principal com espaços.asm"), b=pasta.resolve("dados.asm");
            Path ao=pasta.resolve("a.obj"),bo=pasta.resolve("b.obj"),rel=pasta.resolve("p.rel"),abs=pasta.resolve("p.abs"),tardia=pasta.resolve("tardia.abs");
            Files.writeString(a,PRINCIPAL); Files.writeString(b,DADOS);
            MainLigador.executar("--montar","PRINCIPAL",ao.toString(),a.toString());
            MainLigador.executar("--montar","DADOS",bo.toString(),b.toString());
            MainLigador.executar("--relocavel",rel.toString(),ao.toString(),bo.toString());
            MainLigador.executar("--absoluto","100",abs.toString(),ao.toString(),bo.toString());
            MainLigador.executar("--carregar","100",tardia.toString(),rel.toString());
            igual(Files.readString(abs),Files.readString(tardia),"CLI direta = carga tardia");
            igual(7,executar(new CarregadorRelocador().carregarArquivo(rel,0x100)).lerPalavra(0x108),"carregador por arquivo");
            String anterior=Files.readString(abs);
            Files.writeString(bo,"H 1 DADOS 1\nE\n");
            boolean erro=false;
            try {MainLigador.executar("--absoluto","100",abs.toString(),ao.toString(),bo.toString());}
            catch(IllegalArgumentException esperado){erro=true;}
            verdadeiro(erro,"externo indefinido deve falhar");
            igual(anterior,Files.readString(abs),"erro não sobrescreve saída");
            erro=false;
            try{MainLigador.executar("--montar","PRINCIPAL",a.toString(),a.toString());}
            catch(IllegalArgumentException esperado){erro=true;}
            verdadeiro(erro,"não sobrescreve entrada");
        } finally {
            try(var arquivos=Files.list(pasta)){for(Path p:arquivos.toList())Files.delete(p);}
            Files.delete(pasta);
        }
    }

    void testeChamadaDeSubrotinaEmOutroModulo() {
        ModuloObjeto a=MontadorModular.montar("UM","ROTINA INTUSE\nINICIO +JSUB ROTINA\n +J STOP\nEND INICIO");
        ModuloObjeto b=MontadorModular.montar("DOIS","INTDEF ROTINA\nROTINA LDA #A\nRSUB\nEND");
        CPU cpu=executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a,b)),0x300));
        igual(10L,cpu.obterRegistradores().obterA().obterValor(),"subrotina externa executou e retornou");
        igual(0x302L,cpu.obterRegistradores().obterL().obterValor(),"endereço de retorno após formato 4");
    }

    void testeReferenciasCircularesResolvidasPelasDuasPassagens() {
        ModuloObjeto a=MontadorModular.montar("UM","VOLTA INTUSE\nINTDEF INICIO\nINICIO +J VOLTA\nEND INICIO");
        ModuloObjeto b=MontadorModular.montar("DOIS","INICIO INTUSE\nINTDEF VOLTA\nVOLTA +J INICIO\nEND");
        ProgramaLigado p=Ligador.ligar(List.of(a,b));
        String absoluto=p.fonteAbsoluto(0x100);
        verdadeiro(absoluto.contains("CODE 000100 3f100102"),"referência avante");
        verdadeiro(absoluto.contains("CODE 000102 3f100100"),"referência para módulo anterior");
    }

    void testeIndiretoEPonteiroEmOutroModulo() {
        ModuloObjeto a=MontadorModular.montar("UM","PTR INTUSE\nINICIO +LDA @PTR\n +J STOP\nEND INICIO");
        ModuloObjeto b=MontadorModular.montar("DOIS","INTDEF PTR\nPTR WORD VAL\nVAL WORD F\nEND");
        CPU cpu=executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a,b)),0x700));
        igual(15L,cpu.obterRegistradores().obterA().obterValor(),"campo indireto e ponteiro relocados");
    }

    void testeDadosNegativosEBytesLongosNaoRelocam() {
        ModuloObjeto a=MontadorModular.montar("UM","INICIO +J STOP\nNEG WORD -1\nTXT BYTE C'abcdefg'\nEND INICIO");
        ProgramaLigado p=Ligador.ligar(List.of(a));
        CPU cpu=executar(new CarregadorRelocador().carregar(p,0x100));
        igual(0xFFFFFF,cpu.lerPalavra(0x102),"WORD negativo em complemento de dois");
        igual(0x616263,cpu.lerPalavra(0x103),"primeira palavra da string");
        igual(0x670000,cpu.lerPalavra(0x105),"última palavra preenchida");
    }

    void testeOrigemAposOrgDecrescenteUsaMaiorExtensao() {
        ModuloObjeto a=MontadorModular.montar("UM","ORG 20\nRESW 3\nORG 0\nINICIO +J STOP\nEND INICIO");
        igual(0x23,a.tamanho(),"fim da última linha não perde reserva anterior");
        executar(new CarregadorRelocador().carregar(Ligador.ligar(List.of(a)),0));
    }

    void testeCliEmProcessoSeparado() throws Exception {
        Path pasta=Files.createTempDirectory("ligador-processo-");
        Path fonte=pasta.resolve("um.asm"),obj=pasta.resolve("um.obj"),log=pasta.resolve("log.txt");
        try {
            Files.writeString(fonte,"INICIO +J STOP\nEND INICIO");
            String classes=Path.of(TesteLigador.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            String javaExec=Path.of(System.getProperty("java.home"),"bin","java").toString();
            Process p=new ProcessBuilder(javaExec,"-cp",classes,"ligador.MainLigador","--montar","UM",obj.toString(),fonte.toString())
                .directory(pasta.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if(!p.waitFor(15,java.util.concurrent.TimeUnit.SECONDS)){p.destroyForcibly();throw new AssertionError("CLI não terminou");}
            igual(0,p.exitValue(),"CLI válida");
            verdadeiro(Files.readString(obj).startsWith("H 1 UM"),"arquivo objeto real");
            p=new ProcessBuilder(javaExec,"-cp",classes,"ligador.MainLigador","--invalido")
                .directory(pasta.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if(!p.waitFor(15,java.util.concurrent.TimeUnit.SECONDS)){p.destroyForcibly();throw new AssertionError("CLI não terminou");}
            igual(1,p.exitValue(),"argumentos inválidos retornam erro");
        } finally {Files.deleteIfExists(log);Files.deleteIfExists(obj);Files.deleteIfExists(fonte);Files.delete(pasta);}
    }

    public static void main(String[] args) throws Exception {
        int total=0, falhas=0;
        var metodos=Arrays.stream(TesteLigador.class.getDeclaredMethods()).filter(m->m.getName().startsWith("teste")).sorted(Comparator.comparing(java.lang.reflect.Method::getName)).toList();
        for(var metodo:metodos){
            total++;
            try{metodo.invoke(new TesteLigador());System.out.println("ok " + metodo.getName());}
            catch(java.lang.reflect.InvocationTargetException e){falhas++;System.out.println("FALHA " + metodo.getName());e.getCause().printStackTrace(System.out);}
        }
        System.out.println(total+" teste(s) do ligador: "+(total-falhas)+" ok, "+falhas+" falha(s)");
        if(falhas>0)System.exit(1);
    }
}

package entrada;

import ligador.*;
import montador.MontadorModular;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Coordena montagem separada, ligação e carga para a interface do simulador. */
public final class IntegradorPrograma {
    public enum Relocacao {
        NO_LIGADOR("No ligador"), NA_CARGA("Na carga");
        private final String descricao;
        Relocacao(String descricao) { this.descricao = descricao; }
        @Override public String toString() { return descricao; }
    }
    public record Fonte(Path arquivo, String texto) {}
    public record Resultado(ImagemPrograma imagem, List<Fonte> fontes) {
        public Resultado { fontes = List.copyOf(fontes); }
    }
    private IntegradorPrograma() {}

    public static Resultado carregarArquivos(List<Path> arquivos, int enderecoCarga, Relocacao relocacao) throws IOException {
        List<Fonte> fontes = new ArrayList<>();
        for (Path arquivo : arquivos)
            fontes.add(new Fonte(arquivo.toAbsolutePath().normalize(), Files.readString(arquivo, StandardCharsets.UTF_8)));
        return carregar(fontes, enderecoCarga, relocacao);
    }

    /** Reusa os mesmos fontes no reinício, sem depender de arquivos intermediários. */
    public static Resultado carregar(List<Fonte> fontes, int enderecoCarga, Relocacao relocacao) {
        fontes = List.copyOf(fontes);
        Objects.requireNonNull(relocacao, "Momento da relocação");
        if (fontes.isEmpty()) throw new IllegalArgumentException("Selecione ao menos um módulo");
        // Programas prontos passam diretamente ao carregador, sem nova ligação.
        if (fontes.size() == 1 && tipo(fontes.get(0)).equals("ABS")) {
            return new Resultado(new CarregadorPrograma().analisar(fontes.get(0).texto()), fontes);
        }
        if (fontes.size() == 1 && tipo(fontes.get(0)).equals("P")) {
            return new Resultado(new CarregadorRelocador().analisar(fontes.get(0).texto(), enderecoCarga), fontes);
        }
        List<ModuloObjeto> modulos = new ArrayList<>();
        for (Fonte fonte : fontes) {
            try {
                String tipo = tipo(fonte);
                if (tipo.equals("P")) throw new IllegalArgumentException("Abra o programa .rel sozinho; ele já contém os módulos ligados");
                if (tipo.equals("ABS")) throw new IllegalArgumentException("Abra o programa absoluto sozinho; seus endereços já estão definidos");
                modulos.add(tipo.equals("H") ? FormatoObjeto.lerModulo(fonte.texto())
                    : MontadorModular.montar(nomeModulo(fonte), fonte.texto()));
            } catch (IllegalArgumentException erro) {
                throw new IllegalArgumentException(fonte.arquivo().getFileName() + ": " + erro.getMessage(), erro);
            }
        }
        ProgramaLigado programa = Ligador.ligar(modulos);
        ImagemPrograma imagem = relocacao == Relocacao.NO_LIGADOR
            ? new CarregadorPrograma().analisar(programa.fonteAbsoluto(enderecoCarga))
            : new CarregadorRelocador().carregar(programa, enderecoCarga);
        return new Resultado(imagem, fontes);
    }

    private static String tipo(Fonte fonte) {
        String nome = fonte.arquivo().getFileName().toString().toLowerCase(Locale.ROOT);
        if (nome.endsWith(".rel")) return "P";
        if (nome.endsWith(".obj")) return "H";
        if (nome.endsWith(".abs") || nome.endsWith(".sic")) return "ABS";
        for (String bruta : fonte.texto().replace("\uFEFF", "").split("\\R")) {
            String linha = bruta.split(";", 2)[0].trim();
            if (linha.isEmpty()) continue;
            if (linha.matches("(?i)(ENTRY|STOP|CODE|WORD)(?:\\s+.*)?")) return "ABS";
            if (linha.matches("(?i)[HP]\\s+[0-9]+\\s+.*")) return linha.substring(0, 1).toUpperCase(Locale.ROOT);
            break;
        }
        return "ASM";
    }

    private static String nomeModulo(Fonte fonte) {
        int nivelMacro = 0;
        for (String bruta : fonte.texto().replace("\uFEFF", "").split("\\R")) {
            String linha = bruta.split(";", 2)[0].trim();
            if (linha.matches("(?i)(?:\\S+\\s+)?(?:MACRO|MCDEFN)(?:\\s+.*)?")) { nivelMacro++; continue; }
            if (linha.matches("(?i)(?:MEND|MCEND)(?:\\s+.*)?")) { nivelMacro--; continue; }
            if (nivelMacro != 0) continue;
            if (linha.matches("(?i)END(?:\\s+.*)?")) break;
            Matcher start = Pattern.compile("(?i)^([A-Z_][A-Z0-9_]*)\\s+START(?:\\s+.*)?$").matcher(linha);
            if (start.matches()) return start.group(1);
        }
        String nome = fonte.arquivo().getFileName().toString().replaceFirst("\\.[^.]*$", "").replaceAll("[^A-Za-z0-9_]", "_");
        if (nome.isEmpty() || Character.isDigit(nome.charAt(0))) nome = "MOD_" + nome;
        return nome;
    }
}

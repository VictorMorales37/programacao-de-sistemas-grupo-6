package ligador;

import java.util.*;
import static ligador.ModuloObjeto.*;

/** Formato textual próprio, versionado. Não se apresenta como formato SIC/XE padrão. */
public final class FormatoObjeto {
    private FormatoObjeto() {}
    private record Linha(int numero, String[] campos) {}

    public static ModuloObjeto lerModulo(String texto) {
        List<Linha> linhas = linhas(texto);
        String nome = null;
        int tamanho = 0;
        Integer entrada = null;
        List<Simbolo> simbolos = new ArrayList<>();
        List<Trecho> trechos = new ArrayList<>();
        List<Modificacao> modificacoes = new ArrayList<>();
        boolean fim = false;
        for (Linha linha : linhas) {
            String[] c = linha.campos();
            try {
                if (fim) throw new IllegalArgumentException("Registro após E");
                if (nome == null && !c[0].equals("H")) throw new IllegalArgumentException("Esperado H inicial");
                switch (c[0]) {
                    case "H" -> {
                        quantidade(c, 4);
                        if (nome != null || !c[1].equals("1")) throw new IllegalArgumentException("Cabeçalho duplicado ou versão diferente de 1");
                        nome = nomeValido(c[2]); tamanho = numero(c[3]);
                    }
                    case "D" -> {
                        quantidade(c, 4);
                        if (!c[2].equals("R") && !c[2].equals("A")) throw new IllegalArgumentException("Símbolo deve ser R ou A");
                        simbolos.add(new Simbolo(c[1], numero(c[3]), c[2].equals("R")));
                    }
                    case "T" -> trechos.add(trecho(c));
                    case "M" -> {
                        if (c.length < 6) throw new IllegalArgumentException("M exige campo e termos");
                        List<Termo> termos = new ArrayList<>();
                        long parcela = 0;
                        for (int i = 5; i < c.length; i++) {
                            if (i == 5 && c[i].startsWith("=")) {
                                parcela = inteiroLongo(c[i].substring(1));
                                continue;
                            }
                            if (!c[i].startsWith("+") && !c[i].startsWith("-")) throw new IllegalArgumentException("Termo exige + ou -");
                            termos.add(new Termo(c[i].substring(1), c[i].charAt(0) == '+' ? 1 : -1));
                        }
                        modificacoes.add(new Modificacao(numero(c[1]), numero(c[2]), numero(c[3]), sinal(c[4]), parcela, termos));
                    }
                    case "E" -> {
                        if (c.length != 1 && c.length != 2) throw new IllegalArgumentException("E aceita no máximo a entrada");
                        if (c.length == 2) entrada = numero(c[1]);
                        fim = true;
                    }
                    default -> throw new IllegalArgumentException("Registro desconhecido: " + c[0]);
                }
            } catch (RuntimeException erro) { throw erro(linha, erro); }
        }
        if (nome == null || !fim) throw new IllegalArgumentException("Módulo exige H e E");
        return new ModuloObjeto(nome, tamanho, entrada, simbolos, trechos, modificacoes);
    }

    public static String escreverRelocavel(ProgramaLigado programa) {
        StringBuilder s = new StringBuilder("P 1 %X %X%n".formatted(programa.tamanho(), programa.entrada()));
        programa.simbolos().forEach((nome, e) -> s.append("S %s %s %s%n".formatted(nome, hex(e.valor()), hex(e.coeficienteCarga()))));
        for (Trecho t : programa.trechos())
            s.append("T %X %s %s%n".formatted(t.endereco(), t.executavel() ? "C" : "D", HexFormat.of().formatHex(t.dados())));
        for (ProgramaLigado.Relocacao r : programa.relocacoes())
            s.append("R %X %X %X %s %s %s%n".formatted(r.endereco(), r.inicioNibble(), r.nibbles(),
                r.sinalizado() ? "S" : "U", hex(r.valorBase()), hex(r.coeficienteCarga())));
        return s.append("E\n").toString();
    }

    public static String escreverModulo(ModuloObjeto modulo) {
        StringBuilder s = new StringBuilder("H 1 %s %X%n".formatted(modulo.nome(), modulo.tamanho()));
        for (Simbolo d : modulo.simbolos()) s.append("D %s %s %X%n".formatted(d.nome(), d.relativo() ? "R" : "A", d.valor()));
        for (Trecho t : modulo.trechos()) s.append("T %X %s %s%n".formatted(t.endereco(), t.executavel() ? "C" : "D", HexFormat.of().formatHex(t.dados())));
        for (Modificacao m : modulo.modificacoes()) {
            s.append("M %X %X %X %s =%s".formatted(m.endereco(), m.inicioNibble(), m.nibbles(), m.sinalizado() ? "S" : "U", hex(m.parcela())));
            for (Termo termo : m.termos()) s.append(" ").append(termo.sinal() == 1 ? '+' : '-').append(termo.simbolo());
            s.append('\n');
        }
        s.append("E");
        if (modulo.entrada() != null) s.append(" %X".formatted(modulo.entrada()));
        return s.append('\n').toString();
    }

    public static ProgramaLigado lerRelocavel(String texto) {
        Integer tamanho = null;
        int entrada = 0;
        boolean fim = false;
        List<Trecho> trechos = new ArrayList<>();
        List<ProgramaLigado.Relocacao> relocacoes = new ArrayList<>();
        Map<String, Ligador.Endereco> simbolos = new LinkedHashMap<>();
        for (Linha linha : linhas(texto)) {
            String[] c = linha.campos();
            try {
                if (fim) throw new IllegalArgumentException("Registro após E");
                if (tamanho == null && !c[0].equals("P")) throw new IllegalArgumentException("Esperado P inicial");
                switch (c[0]) {
                    case "P" -> {
                        quantidade(c, 4);
                        if (tamanho != null || !c[1].equals("1")) throw new IllegalArgumentException("Cabeçalho duplicado ou versão diferente de 1");
                        tamanho = numero(c[2]); entrada = numero(c[3]);
                    }
                    case "T" -> trechos.add(trecho(c));
                    case "R" -> {
                        quantidade(c, 7);
                        relocacoes.add(new ProgramaLigado.Relocacao(numero(c[1]), numero(c[2]), numero(c[3]),
                            sinal(c[4]), inteiroLongo(c[5]), inteiroLongo(c[6])));
                    }
                    case "S" -> {
                        quantidade(c, 4);
                        if (simbolos.putIfAbsent(nomeValido(c[1]), new Ligador.Endereco(inteiroLongo(c[2]), inteiroLongo(c[3]))) != null)
                            throw new IllegalArgumentException("Símbolo duplicado");
                    }
                    case "E" -> { quantidade(c, 1); fim = true; }
                    default -> throw new IllegalArgumentException("Registro desconhecido: " + c[0]);
                }
            } catch (RuntimeException erro) { throw erro(linha, erro); }
        }
        if (tamanho == null || !fim) throw new IllegalArgumentException("Programa relocável exige P e E");
        return new ProgramaLigado(tamanho, entrada, trechos, relocacoes, simbolos);
    }

    private static List<Linha> linhas(String texto) {
        if (texto.startsWith("\uFEFF")) texto = texto.substring(1);
        String[] linhas = texto.split("\\R");
        List<Linha> resultado = new ArrayList<>();
        for (int i = 0; i < linhas.length; i++) {
            String codigo = linhas[i].split(";", 2)[0].trim();
            if (!codigo.isEmpty()) resultado.add(new Linha(i + 1, codigo.toUpperCase(Locale.ROOT).split("\\s+")));
        }
        return resultado;
    }

    private static Trecho trecho(String[] c) {
        quantidade(c, 4);
        if (!c[2].equals("C") && !c[2].equals("D")) throw new IllegalArgumentException("T exige C (código) ou D (dados)");
        return new Trecho(numero(c[1]), HexFormat.of().parseHex(c[3]), c[2].equals("C"));
    }

    private static boolean sinal(String c) {
        if (!c.equals("U") && !c.equals("S")) throw new IllegalArgumentException("Campo exige U ou S");
        return c.equals("S");
    }

    static int numero(String c) {
        long valor = inteiroLongo(c);
        if (valor < 0 || valor > 0xFFFFFF) throw new IllegalArgumentException("Número fora de 0..FFFFFF: " + c);
        return (int) valor;
    }

    private static long inteiroLongo(String c) {
        if (!c.matches("-?[0-9A-Fa-f]+")) throw new IllegalArgumentException("Esperado hexadecimal: " + c);
        return Long.parseLong(c, 16);
    }
    private static String hex(long valor) { return Long.toString(valor, 16).toUpperCase(Locale.ROOT); }
    private static void quantidade(String[] c, int n) {
        if (c.length != n) throw new IllegalArgumentException(c[0] + " exige " + (n - 1) + " campo(s)");
    }
    private static IllegalArgumentException erro(Linha linha, RuntimeException erro) {
        return new IllegalArgumentException("Linha " + linha.numero() + ": " + erro.getMessage(), erro);
    }
}

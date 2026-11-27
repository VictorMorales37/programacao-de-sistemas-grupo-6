package ligador;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Contrato explícito de entrada do ligador. Endereços e tamanho são em palavras. */
public record ModuloObjeto(String nome, int tamanho, Integer entrada, List<Simbolo> simbolos,
                           List<Trecho> trechos, List<Modificacao> modificacoes) {
    public ModuloObjeto {
        nome = nomeValido(nome);
        simbolos = List.copyOf(simbolos);
        trechos = List.copyOf(trechos);
        modificacoes = List.copyOf(modificacoes);
    }

    /** Relativo: deslocamento a partir do início do módulo. Absoluto: constante. */
    public record Simbolo(String nome, int valor, boolean relativo) {
        public Simbolo { nome = nomeValido(nome); }
    }

    public record Trecho(int endereco, byte[] dados, boolean executavel) {
        public Trecho { dados = dados.clone(); }
        @Override public byte[] dados() { return dados.clone(); }
    }

    /** Expressão de relocação: valor já no campo + soma dos termos. */
    public record Termo(String simbolo, int sinal) {
        public Termo {
            simbolo = nomeValido(simbolo);
            if (sinal != 1 && sinal != -1) throw new IllegalArgumentException("Sinal deve ser +1 ou -1");
        }
    }

    /** Campo dentro de um T: índice de nibble (meio byte), comprimento e complemento de dois. */
    public record Modificacao(int endereco, int inicioNibble, int nibbles, boolean sinalizado,
                              long parcela, List<Termo> termos) {
        public Modificacao(int endereco, int inicioNibble, int nibbles, boolean sinalizado, List<Termo> termos) {
            this(endereco, inicioNibble, nibbles, sinalizado, 0, termos);
        }
        public Modificacao {
            termos = List.copyOf(termos);
        }
    }

    static String nomeValido(String nome) {
        Objects.requireNonNull(nome, "Nome ausente");
        if (!nome.matches("[A-Za-z_][A-Za-z0-9_]*"))
            throw new IllegalArgumentException("Nome inválido: " + nome);
        return nome.toUpperCase(Locale.ROOT);
    }
}

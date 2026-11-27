package ligador;

import java.util.*;
import memoria.Memoria;
import static ligador.ModuloObjeto.*;

/** Duas passagens sobre módulos objeto; não remonta nem interpreta o fonte assembly. */
public final class Ligador {
    private Ligador() {}
    public record Endereco(long valor, long coeficienteCarga) {}
    private record Posicao(ModuloObjeto modulo, int inicio) {}

    public static ProgramaLigado ligar(List<ModuloObjeto> modulos) {
        if (modulos.isEmpty()) throw new IllegalArgumentException("Nenhum módulo informado");
        Map<String, Endereco> globais = new LinkedHashMap<>();
        List<Posicao> posicoes = new ArrayList<>();
        int tamanho = 0;
        Integer entrada = null;

        // PASSAGEM 1: alocação das seções e tabela global de definições externas.
        for (ModuloObjeto modulo : List.copyOf(modulos)) {
            validarTrechos(modulo.tamanho(), modulo.trechos());
            int inicio = tamanho;
            tamanho = Math.addExact(tamanho, modulo.tamanho());
            validarTamanho(tamanho);
            inserir(globais, modulo.nome(), new Endereco(inicio, 1));
            for (Simbolo simbolo : modulo.simbolos()) {
                if (simbolo.valor() < 0 || simbolo.valor() > 0xFFFFFF
                        || (simbolo.relativo() && simbolo.valor() > modulo.tamanho()))
                    throw new IllegalArgumentException("Símbolo fora da seção: " + simbolo.nome());
                inserir(globais, simbolo.nome(), new Endereco(
                    simbolo.valor() + (simbolo.relativo() ? inicio : 0L), simbolo.relativo() ? 1 : 0));
            }
            if (modulo.entrada() != null) {
                if (entrada != null) throw new IllegalArgumentException("Mais de um ponto de entrada");
                if (modulo.trechos().stream().noneMatch(t -> t.executavel() && t.endereco() == modulo.entrada()))
                    throw new IllegalArgumentException("Entrada não aponta para instrução em " + modulo.nome());
                entrada = Math.addExact(inicio, modulo.entrada());
            }
            posicoes.add(new Posicao(modulo, inicio));
        }
        if (entrada == null) throw new IllegalArgumentException("Ponto de entrada não informado");
        inserir(globais, "__FIM_PROGRAMA", new Endereco(tamanho, 1));

        List<Trecho> trechos = new ArrayList<>();
        List<ProgramaLigado.Relocacao> relocacoes = new ArrayList<>();
        // PASSAGEM 2: cópia e resolução das referências, inclusive a módulos posteriores.
        for (Posicao posicao : posicoes) {
            ModuloObjeto modulo = posicao.modulo();
            Map<Integer, Trecho> locais = new HashMap<>();
            for (Trecho t : modulo.trechos()) {
                locais.put(t.endereco(), t);
                trechos.add(new Trecho(posicao.inicio() + t.endereco(), t.dados(), t.executavel()));
            }
            for (Modificacao m : modulo.modificacoes()) {
                Trecho trecho = locais.get(m.endereco());
                validarCampo(trecho, m.inicioNibble(), m.nibbles());
                long valor = Math.addExact(lerCampo(trecho.dados(), m.inicioNibble(), m.nibbles(), m.sinalizado()), m.parcela());
                long coeficiente = 0;
                for (Termo termo : m.termos()) {
                    Endereco simbolo = globais.get(termo.simbolo());
                    if (simbolo == null) throw new IllegalArgumentException(
                        "Símbolo externo indefinido: " + termo.simbolo() + " em " + modulo.nome());
                    valor = Math.addExact(valor, Math.multiplyExact(termo.sinal(), simbolo.valor()));
                    coeficiente = Math.addExact(coeficiente, termo.sinal() * simbolo.coeficienteCarga());
                }
                relocacoes.add(new ProgramaLigado.Relocacao(posicao.inicio() + m.endereco(),
                    m.inicioNibble(), m.nibbles(), m.sinalizado(), valor, coeficiente));
            }
        }
        return new ProgramaLigado(tamanho, entrada, trechos, relocacoes, globais);
    }

    public static String ligarAbsoluto(List<ModuloObjeto> modulos, int enderecoCarga) {
        return ligar(modulos).fonteAbsoluto(enderecoCarga);
    }

    private static void inserir(Map<String, Endereco> tabela, String nome, Endereco valor) {
        if (tabela.putIfAbsent(nome, valor) != null)
            throw new IllegalArgumentException("Símbolo ou módulo duplicado: " + nome);
    }

    static void validarTamanho(int tamanho) {
        // STOP precisa continuar apontando para uma palavra válida na memória existente.
        if (tamanho <= 0 || tamanho >= Memoria.TAMANHO_PADRAO / 3)
            throw new IllegalArgumentException("Tamanho fora da memória disponível: " + tamanho);
    }

    static void validarTrechos(int tamanho, List<Trecho> trechos) {
        validarTamanho(tamanho);
        BitSet ocupado = new BitSet();
        for (Trecho t : trechos) {
            int bytes = t.dados().length;
            long fim = t.endereco() + (bytes + 2L) / 3;
            if (bytes == 0 || t.endereco() < 0 || fim > tamanho)
                throw new IllegalArgumentException("Trecho fora da seção");
            if (t.executavel() && (bytes < 2 || bytes > 4))
                throw new IllegalArgumentException("Instrução deve conter 2, 3 ou 4 bytes");
            int colisao = ocupado.nextSetBit(t.endereco());
            if (colisao >= 0 && colisao < fim) throw new IllegalArgumentException("Sobreposição de trechos");
            ocupado.set(t.endereco(), (int) fim);
        }
    }

    static void validarCampo(Trecho t, int inicio, int quantidade) {
        if (t == null || inicio < 0 || quantidade < 1 || quantidade > 6
                || (long) inicio + quantidade > t.dados().length * 2L)
            throw new IllegalArgumentException("Campo de relocação inválido ou sem trecho");
    }

    static long lerCampo(byte[] dados, int inicio, int n, boolean sinalizado) {
        long valor = 0;
        for (int i = inicio; i < inicio + n; i++)
            valor = (valor << 4) | ((dados[i / 2] >>> (i % 2 == 0 ? 4 : 0)) & 15);
        if (sinalizado && (valor & (1L << (n * 4 - 1))) != 0) valor -= 1L << (n * 4);
        return valor;
    }

    static void escreverCampo(byte[] dados, int inicio, int n, boolean sinalizado, long valor) {
        long minimo = sinalizado ? -(1L << (n * 4 - 1)) : 0;
        long maximo = sinalizado ? (1L << (n * 4 - 1)) - 1 : (1L << (n * 4)) - 1;
        if (valor < minimo || valor > maximo)
            throw new IllegalArgumentException("Overflow de relocação: " + valor + " não cabe em " + (n * 4) + " bits");
        for (int i = inicio + n - 1; i >= inicio; i--) {
            int shift = i % 2 == 0 ? 4 : 0;
            dados[i / 2] = (byte) ((dados[i / 2] & ~(15 << shift)) | ((valor & 15) << shift));
            valor >>= 4;
        }
    }
}

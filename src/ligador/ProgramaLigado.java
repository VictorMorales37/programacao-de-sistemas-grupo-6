package ligador;

import entrada.CarregadorPrograma;
import java.util.*;
import memoria.Memoria;
import static ligador.ModuloObjeto.*;

/** Símbolos já resolvidos. Resta apenas valorBase + coeficiente * endereço de carga. */
public final class ProgramaLigado {
    public record Relocacao(int endereco, int inicioNibble, int nibbles, boolean sinalizado,
                            long valorBase, long coeficienteCarga) {}
    private final int tamanho;
    private final int entrada;
    private final List<Trecho> trechos;
    private final List<Relocacao> relocacoes;
    private final Map<String, Ligador.Endereco> simbolos;

    ProgramaLigado(int tamanho, int entrada, List<Trecho> trechos, List<Relocacao> ajustes,
                   Map<String, Ligador.Endereco> simbolos) {
        Ligador.validarTrechos(tamanho, trechos);
        if (trechos.stream().noneMatch(t -> t.executavel() && t.endereco() == entrada))
            throw new IllegalArgumentException("Entrada não aponta para instrução");
        this.tamanho = tamanho;
        this.entrada = entrada;
        this.simbolos = Collections.unmodifiableMap(new LinkedHashMap<>(simbolos));
        Map<Integer, Trecho> copias = new LinkedHashMap<>();
        trechos.forEach(t -> copias.put(t.endereco(), t));
        Map<Integer, BitSet> ocupados = new HashMap<>();
        List<Relocacao> pendentes = new ArrayList<>();
        for (Relocacao r : ajustes) {
            Trecho t = copias.get(r.endereco());
            Ligador.validarCampo(t, r.inicioNibble(), r.nibbles());
            BitSet bits = ocupados.computeIfAbsent(r.endereco(), k -> new BitSet());
            int fim = r.inicioNibble() + r.nibbles();
            int colisao = bits.nextSetBit(r.inicioNibble());
            if (colisao >= 0 && colisao < fim)
                throw new IllegalArgumentException("Campos de relocação sobrepostos; reúna os termos em um único M");
            bits.set(r.inicioNibble(), fim);
            if (r.coeficienteCarga() == 0) {
                byte[] dados = t.dados();
                Ligador.escreverCampo(dados, r.inicioNibble(), r.nibbles(), r.sinalizado(), r.valorBase());
                copias.put(t.endereco(), new Trecho(t.endereco(), dados, t.executavel()));
            } else {
                pendentes.add(r);
            }
        }
        this.trechos = List.copyOf(copias.values());
        this.relocacoes = List.copyOf(pendentes);
    }

    public int tamanho() { return tamanho; }
    public int entrada() { return entrada; }
    public List<Trecho> trechos() { return trechos; }
    public List<Relocacao> relocacoes() { return relocacoes; }
    public Map<String, Ligador.Endereco> simbolos() { return simbolos; }

    /** Saída compatível com o CarregadorPrograma absoluto, sem alterar esse carregador. */
    public String fonteAbsoluto(int carga) {
        if (carga < 0 || (long) carga + tamanho >= Memoria.TAMANHO_PADRAO / 3)
            throw new IllegalArgumentException("Endereço de carga e STOP fora da memória");
        Map<Integer, byte[]> dados = new LinkedHashMap<>();
        trechos.forEach(t -> dados.put(t.endereco(), t.dados()));
        for (Relocacao r : relocacoes) {
            long valor = Math.addExact(r.valorBase(), Math.multiplyExact(r.coeficienteCarga(), carga));
            Ligador.escreverCampo(dados.get(r.endereco()), r.inicioNibble(), r.nibbles(), r.sinalizado(), valor);
        }
        StringBuilder fonte = new StringBuilder("ENTRY %06X%nSTOP %06X%n".formatted(carga + entrada, carga + tamanho));
        for (Trecho t : trechos) {
            byte[] bytes = dados.get(t.endereco());
            if (t.executavel()) {
                fonte.append("CODE %06X %s%n".formatted(carga + t.endereco(), HexFormat.of().formatHex(bytes)));
            } else {
                for (int i = 0; i < bytes.length; i += 3) {
                    int valor = 0;
                    for (int j = 0; j < 3; j++) valor = (valor << 8) | (i + j < bytes.length ? bytes[i + j] & 255 : 0);
                    fonte.append("WORD %06X %06X%n".formatted(carga + t.endereco() + i / 3, valor));
                }
            }
        }
        String resultado = fonte.toString();
        new CarregadorPrograma().analisar(resultado); // Confere também formato real das instruções.
        return resultado;
    }
}

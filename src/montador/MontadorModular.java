package montador;

import java.util.*;
import java.util.regex.*;
import ligador.ModuloObjeto;
import static ligador.ModuloObjeto.*;

/**
 * Entrada adicional para montagem separada. Reutiliza a codificação do Montador;
 * operandos a ligar recebem campos provisórios e tabelas explícitas de modificação.
 * Montador.montar continua intacto para o fluxo absoluto existente.
 */
public final class MontadorModular {
    private record Expressao(long constante, Map<String, Integer> termos) {
        Expressao somar(Expressao outra, int sinal) {
            Map<String, Integer> novos = new LinkedHashMap<>(termos);
            outra.termos.forEach((k, v) -> novos.merge(k, sinal * v, Math::addExact));
            novos.values().removeIf(v -> v == 0);
            return new Expressao(Math.addExact(constante, Math.multiplyExact(outra.constante, sinal)), novos);
        }
    }
    private static final Pattern PARCELA = Pattern.compile("([+-]?)([A-Za-z_][A-Za-z0-9_]*|[0-9][0-9A-Fa-f]*)");
    private MontadorModular() {}

    public static ModuloObjeto montar(String nome, String fonte) {
        nome = identificador(nome);
        String[] originais = ProcessadorMacros.processar(fonte).split("\\R", -1);
        String[] preparados = originais.clone();
        Map<Integer, Linha> linhas = new LinkedHashMap<>();
        Set<String> externos = new LinkedHashSet<>();
        Set<String> globais = new LinkedHashSet<>();
        Map<String, String> aliases = new LinkedHashMap<>();
        Set<String> rotulos = new HashSet<>();
        String entradaTexto = null;
        int origem = 0;
        boolean terminou = false;
        for (int i = 0; i < originais.length; i++) {
            if (terminou) { preparados[i] = ""; continue; }
            String codigo = originais[i].split(";", 2)[0].trim();
            if (codigo.isEmpty()) continue;
            String[] c = codigo.toUpperCase(Locale.ROOT).split("\\s+");
            if (c[0].equals("INTDEF") || c[0].equals("GLOB") || c[0].equals("EXTERN")) {
                Set<String> conjunto = c[0].equals("EXTERN") ? externos : globais;
                String lista = codigo.substring(c[0].length()).trim();
                if (lista.isEmpty()) throw erro(i + 1, "Diretiva externa sem símbolos");
                for (String s : lista.split(",", -1))
                    if (!conjunto.add(identificador(s.trim()))) throw erro(i + 1, "Declaração externa duplicada: " + s);
                preparados[i] = ""; continue;
            }
            if (c.length >= 2 && c[1].equals("INTUSE")) {
                if (c.length != 2 || !externos.add(identificador(c[0]))) throw erro(i + 1, "INTUSE inválido ou duplicado");
                preparados[i] = ""; continue;
            }
            Linha linha = Linha.ler(i + 1, originais[i]);
            linhas.put(i + 1, linha);
            if (linha.rotulo() != null) rotulos.add(identificador(linha.rotulo()));
            String op = linha.operador();
            if (op.equals("START")) {
                if (linha.operandos().size() == 1) origem = numero(linha.operandos().get(0));
                if (linha.rotulo() != null && !nome.equalsIgnoreCase(linha.rotulo()))
                    throw erro(i + 1, "Nome do módulo deve coincidir com o rótulo START");
            }
            if (op.equals("EQU") && linha.rotulo() != null && linha.operandos().size() == 1)
                aliases.put(identificador(linha.rotulo()), linha.operandos().get(0));
            if (op.equals("END")) {
                if (linha.operandos().size() > 1) throw erro(i + 1, "END aceita um ponto de entrada");
                entradaTexto = linha.operandos().isEmpty() ? null : linha.operandos().get(0);
                preparados[i] = " END"; terminou = true; continue;
            }
            TabelaInstrucoes instrucao = TabelaInstrucoes.de(op);
            if (op.equals("BASE")) {
                if (linha.operandos().size() != 1) throw erro(i + 1, "BASE exige um operando");
                preparados[i] = " BASE 0";
            } else if (op.equals("WORD") || (instrucao != null && instrucao.formato() != 2 && instrucao != TabelaInstrucoes.RSUB)) {
                if (linha.operandos().isEmpty()) throw erro(i + 1, "Operando ausente");
                String primeiro = linha.operandos().get(0);
                String prefixo = primeiro.startsWith("#") ? "#" : primeiro.startsWith("@") ? "@" : "";
                preparados[i] = (linha.rotulo() == null ? "" : linha.rotulo() + " ")
                    + (linha.formato4() ? "+" : "") + op + " " + (op.equals("WORD") ? "" : prefixo) + "0";
            }
        }
        if (!terminou) throw new IllegalArgumentException("Módulo exige END (END rótulo no módulo principal)");
        for (String externo : externos)
            if (rotulos.contains(externo) || externo.equals(nome)) throw new IllegalArgumentException("Símbolo externo também definido localmente: " + externo);

        // O montador existente calcula posições/reservas e gera os opcodes uma única vez.
        ProgramaMontado montado = Montador.montar(String.join("\n", preparados));
        if (!montado.validada()) throw new IllegalArgumentException("Erros de montagem: " + montado.erros());
        Map<String, Expressao> valores = new LinkedHashMap<>();
        for (ProgramaMontado.Simbolo simbolo : montado.tabelaSimbolos()) {
            String s = simbolo.nome().toUpperCase(Locale.ROOT);
            if (!aliases.containsKey(s) && (!s.equals("STOP") || rotulos.contains("STOP")))
                valores.put(s, relativo(simbolo.endereco() - origem, nome));
        }
        valores.put(nome, relativo(0, nome));
        for (Map.Entry<String, String> alias : aliases.entrySet())
            valores.put(alias.getKey(), avaliar(alias.getValue(), valores, Set.of()));
        if (!rotulos.contains("STOP")) valores.put("STOP", relativo(0, "__FIM_PROGRAMA"));

        int tamanho = 0;
        Map<Integer, ProgramaMontado.Entrada> porEndereco = new HashMap<>();
        for (ProgramaMontado.Entrada e : montado.entradas()) porEndereco.put(e.endereco(), e);
        List<Trecho> trechos = new ArrayList<>();
        List<Modificacao> modificacoes = new ArrayList<>();
        Expressao base = null;
        for (ProgramaMontado.LinhaListagem item : montado.listagem()) {
            Linha linha = linhas.get(item.numero());
            if (linha.operador().equals("BASE")) { base = avaliar(linha.operandos().get(0), valores, externos); continue; }
            if (item.endereco() < 0) continue;
            int endereco = item.endereco() - origem;
            if (endereco < 0) throw erro(item.numero(), "ORG posiciona conteúdo antes da origem do módulo");
            if (linha.operador().equals("RESW") || linha.operador().equals("RESB")) {
                int n = numero(linha.operandos().get(0));
                if (linha.operador().equals("RESB")) n = (n + 2) / 3;
                tamanho = Math.max(tamanho, Math.addExact(endereco, n));
                continue;
            }
            ProgramaMontado.Entrada e = porEndereco.get(item.endereco());
            if (e == null) continue;
            byte[] dados = e.dados();
            tamanho = Math.max(tamanho, endereco + (dados.length + 2) / 3);
            TabelaInstrucoes instrucao = TabelaInstrucoes.de(linha.operador());
            if (linha.operador().equals("WORD") || (instrucao != null && instrucao.formato() != 2 && instrucao != TabelaInstrucoes.RSUB)) {
                List<String> operandos = new ArrayList<>(linha.operandos());
                boolean palavra = linha.operador().equals("WORD");
                boolean indexado = !palavra && operandos.size() > 1 && operandos.get(operandos.size() - 1).equalsIgnoreCase("X");
                if (indexado) operandos.remove(operandos.size() - 1);
                String texto = String.join("", operandos);
                boolean imediato = texto.startsWith("#");
                boolean indireto = texto.startsWith("@");
                if (indexado && (imediato || indireto)) throw erro(item.numero(), "Indexação exige endereçamento simples");
                if (!palavra && (imediato || indireto)) texto = texto.substring(1);
                Expressao expressao = avaliar(texto, valores, externos);
                int inicio = palavra ? 0 : 3;
                int nibbles = palavra ? 6 : linha.formato4() ? 5 : 3;
                boolean sinalizado = palavra && expressao.termos().isEmpty() && expressao.constante() < 0;
                if (!palavra) {
                    if (indexado) dados[1] |= (byte) 0x80;
                    // PC/base relativos somente quando a diferença é conhecida e cabe no campo.
                    if (!linha.formato4() && !imediato && expressao.constante() > 0xFFF) {
                        Expressao pc = expressao.somar(relativo(endereco + 1, nome), -1);
                        Expressao b = base == null ? null : expressao.somar(base, -1);
                        if (pc.termos().isEmpty() && pc.constante() >= -0x800 && pc.constante() <= 0x7FF) {
                            dados[1] |= 0x20; expressao = pc; sinalizado = true;
                        } else if (b != null && b.termos().isEmpty() && b.constante() >= 0 && b.constante() <= 0xFFF) {
                            dados[1] |= 0x40; expressao = b;
                        }
                    }
                }
                List<Termo> termos = new ArrayList<>();
                for (Map.Entry<String, Integer> termo : expressao.termos().entrySet())
                    for (int j = 0; j < Math.abs(termo.getValue()); j++) termos.add(new Termo(termo.getKey(), Integer.signum(termo.getValue())));
                modificacoes.add(new Modificacao(endereco, inicio, nibbles, sinalizado, expressao.constante(), termos));
            }
            trechos.add(new Trecho(endereco, dados, e.executavel()));
        }
        List<Simbolo> definicoes = new ArrayList<>();
        for (String s : globais) {
            Expressao valor = valores.get(s);
            if (valor == null || s.equals("STOP") && !rotulos.contains("STOP")) throw new IllegalArgumentException("INTDEF sem definição local: " + s);
            boolean relativo = valor.termos().equals(Map.of(nome, 1));
            if (!relativo && !valor.termos().isEmpty()) throw new IllegalArgumentException("Definição global não é absoluta nem relativa: " + s);
            if (!s.equals(nome)) definicoes.add(new Simbolo(s, Math.toIntExact(valor.constante()), relativo));
        }
        Integer entrada = null;
        if (entradaTexto != null) {
            Expressao valor = avaliar(entradaTexto, valores, Set.of());
            if (valor.termos().equals(Map.of(nome, 1))) entrada = Math.toIntExact(valor.constante());
            else if (valor.termos().isEmpty()) entrada = Math.toIntExact(valor.constante() - origem);
            else throw new IllegalArgumentException("END exige entrada local");
        }
        // Valida posições, reservas e sobreposições mesmo antes de ligar a outros módulos.
        validarEspacos(montado, linhas, origem, tamanho);
        return new ModuloObjeto(nome, tamanho, entrada, definicoes, trechos, modificacoes);
    }

    private static void validarEspacos(ProgramaMontado montado, Map<Integer, Linha> linhas, int origem, int tamanho) {
        if (tamanho <= 0 || tamanho >= memoria.Memoria.TAMANHO_PADRAO / 3) throw new IllegalArgumentException("Tamanho inválido do módulo");
        BitSet ocupado = new BitSet();
        for (ProgramaMontado.LinhaListagem item : montado.listagem()) {
            if (item.endereco() < 0) continue;
            Linha l = linhas.get(item.numero());
            int n = (item.codigo().length() / 2 + 2) / 3;
            if (l.operador().equals("RESW")) n = numero(l.operandos().get(0));
            if (l.operador().equals("RESB")) n = (numero(l.operandos().get(0)) + 2) / 3;
            int inicio = item.endereco() - origem;
            int colisao = ocupado.nextSetBit(inicio);
            if (n > 0 && colisao >= 0 && colisao < inicio + n) throw erro(item.numero(), "Sobreposição de código, dados ou reservas");
            ocupado.set(inicio, inicio + n);
        }
    }

    private static Expressao relativo(long valor, String modulo) { return new Expressao(valor, Map.of(modulo, 1)); }
    private static Expressao avaliar(String texto, Map<String, Expressao> locais, Set<String> externos) {
        String s = texto.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        Matcher matcher = PARCELA.matcher(s);
        Expressao resultado = new Expressao(0, Map.of());
        int posicao = 0;
        while (matcher.find()) {
            if (matcher.start() != posicao || (posicao > 0 && matcher.group(1).isEmpty()))
                throw new IllegalArgumentException("Expressão inválida: " + texto);
            String nome = matcher.group(2);
            Expressao parcela = locais.get(nome);
            if (parcela == null && externos.contains(nome)) parcela = relativo(0, nome);
            if (parcela == null && nome.matches("[0-9A-F]{1,6}")) parcela = new Expressao(numero(nome), Map.of());
            if (parcela == null) throw new IllegalArgumentException("Símbolo não definido: " + nome + "; declare INTUSE se for externo");
            resultado = resultado.somar(parcela, matcher.group(1).equals("-") ? -1 : 1);
            posicao = matcher.end();
        }
        if (posicao == 0 || posicao != s.length()) throw new IllegalArgumentException("Expressão inválida: " + texto);
        return resultado;
    }
    private static int numero(String s) {
        if (!s.matches("(?i)[0-9A-F]{1,6}")) throw new IllegalArgumentException("Esperado hexadecimal: " + s);
        return Integer.parseInt(s, 16);
    }
    private static String identificador(String s) {
        if (!s.matches("[A-Za-z_][A-Za-z0-9_]*") || s.equalsIgnoreCase("__FIM_PROGRAMA"))
            throw new IllegalArgumentException("Identificador inválido ou reservado: " + s);
        return s.toUpperCase(Locale.ROOT);
    }
    private static IllegalArgumentException erro(int linha, String mensagem) {
        return new IllegalArgumentException("Linha " + linha + ": " + mensagem);
    }
}

package ligador;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Entrada própria para não alterar Main, montador ou interface já existentes. */
public final class MainLigador {
    private MainLigador() {}
    public static void main(String[] args) {
        try { executar(args); }
        catch (Exception erro) {
            System.err.println("Erro de ligação/relocação: " + erro.getMessage());
            System.exit(1);
        }
    }

    public static void executar(String... args) throws java.io.IOException {
        if (args.length == 0) throw uso();
        if (args[0].equals("--montar")) {
            if (args.length != 4) throw uso();
            Path fonte = Path.of(args[3]).toAbsolutePath().normalize();
            Path saida = Path.of(args[2]).toAbsolutePath().normalize();
            if (fonte.equals(saida) || (Files.exists(saida) && Files.isSameFile(fonte, saida)))
                throw new IllegalArgumentException("Saída não pode sobrescrever fonte");
            ModuloObjeto modulo = montador.MontadorModular.montar(args[1], Files.readString(fonte, StandardCharsets.UTF_8));
            Files.writeString(saida, FormatoObjeto.escreverModulo(modulo), StandardCharsets.UTF_8);
            System.out.println("Módulo objeto gerado em " + saida);
            return;
        }
        boolean absoluto = args[0].equals("--absoluto");
        boolean carga = args[0].equals("--carregar");
        boolean relocavel = args[0].equals("--relocavel");
        int primeiroModulo = relocavel ? 2 : 3;
        if ((!absoluto && !carga && !relocavel) || args.length <= primeiroModulo
                || (carga && args.length != 4)) throw uso();
        int base = relocavel ? 0 : FormatoObjeto.numero(args[1]);
        Path saida = Path.of(args[primeiroModulo - 1]).toAbsolutePath().normalize();
        List<Path> entradas = new ArrayList<>();
        for (int i = primeiroModulo; i < args.length; i++) {
            Path entrada = Path.of(args[i]).toAbsolutePath().normalize();
            if (entrada.equals(saida) || (Files.exists(saida) && Files.isSameFile(entrada, saida)))
                throw new IllegalArgumentException("Saída não pode sobrescrever módulo de entrada");
            entradas.add(entrada);
        }
        ProgramaLigado ligado;
        if (carga) {
            ligado = FormatoObjeto.lerRelocavel(Files.readString(entradas.get(0), StandardCharsets.UTF_8));
        } else {
            List<ModuloObjeto> modulos = new ArrayList<>();
            for (Path entrada : entradas) modulos.add(FormatoObjeto.lerModulo(Files.readString(entrada, StandardCharsets.UTF_8)));
            ligado = Ligador.ligar(modulos);
        }
        String resultado = relocavel ? FormatoObjeto.escreverRelocavel(ligado) : ligado.fonteAbsoluto(base);
        // Nenhuma escrita ocorre antes de terminar leitura, ligação e validação.
        Files.writeString(saida, resultado, StandardCharsets.UTF_8);
        System.out.println("Gerado " + saida);
    }

    private static IllegalArgumentException uso() {
        return new IllegalArgumentException("Uso: ligador.MainLigador --montar NOME saida.obj fonte.asm | --relocavel saida.rel modulo.obj [...] | "
            + "--absoluto BASE_HEX saida.abs modulo.obj [...] | --carregar BASE_HEX saida.abs programa.rel");
    }
}

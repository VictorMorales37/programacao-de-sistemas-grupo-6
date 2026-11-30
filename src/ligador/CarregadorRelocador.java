package ligador;

import entrada.CarregadorPrograma;
import entrada.ImagemPrograma;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Finaliza a relocação apenas quando o endereço de carga se torna conhecido. */
public final class CarregadorRelocador {
    /** Recebe a saída já ligada, sem remontar nem resolver símbolos novamente. */
    public ImagemPrograma analisar(String fonte, int enderecoCarga) {
        return carregar(FormatoObjeto.lerRelocavel(fonte), enderecoCarga);
    }

    public ImagemPrograma carregar(ProgramaLigado programa, int enderecoCarga) {
        return new CarregadorPrograma().analisar(programa.fonteAbsoluto(enderecoCarga));
    }

    public ImagemPrograma carregarArquivo(Path arquivo, int enderecoCarga) throws IOException {
        return analisar(Files.readString(arquivo, StandardCharsets.UTF_8), enderecoCarga);
    }
}

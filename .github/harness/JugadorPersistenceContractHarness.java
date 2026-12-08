import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.formulamanager.sokker.entity.Jugador;

/** Verifies the persistence adapter can retain opaque legacy data and transfer metadata safely. */
public final class JugadorPersistenceContractHarness {
    public static void main(String[] args) {
        Jugador current = new Jugador();
        current.setJornada_traspaso(null);
        require(current.getJornada_traspaso() == null,
                "An unknown legacy transfer boundary must remain null");

        current.setJornada_traspaso(Integer.valueOf(42));
        require(Integer.valueOf(42).equals(current.getJornada_traspaso()),
                "Transfer boundary did not round-trip");

        List<String> source = new ArrayList<String>(Arrays.asList("future-field-a", "future-field-b"));
        current.setCamposExtraSerializacion(source);
        source.clear();
        require(current.getCamposExtraSerializacion().equals(
                Arrays.asList("future-field-a", "future-field-b")),
                "Entity retained a caller-owned mutable list");

        List<String> exposed = current.getCamposExtraSerializacion();
        exposed.clear();
        require(current.getCamposExtraSerializacion().size() == 2,
                "Persistence adapter can mutate the entity's opaque fields");

        Jugador previous = new Jugador();
        previous.setCamposExtraSerializacion(Arrays.asList("historical-future-field"));
        current.setOriginal(previous);
        require(current.getOriginal().getCamposExtraSerializacion().equals(
                Arrays.asList("historical-future-field")),
                "Opaque fields on historical snapshots are not accessible");

        System.out.println("JugadorPersistenceContractHarness: OK");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

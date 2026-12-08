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


        // A transfer keeps the origin account's training strictly before the
        // boundary; the boundary round itself belongs to the destination.
        com.formulamanager.sokker.entity.Usuario origin =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(101), "Origin");
        com.formulamanager.sokker.entity.Usuario destination =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(202), "Destination");
        Jugador transferred = new Jugador();
        transferred.setPid(Integer.valueOf(9001));
        transferred.setUsuario(destination);
        transferred.setUsuario2(origin);
        transferred.setJornada_traspaso(Integer.valueOf(42));

        transferred.setJornada(Integer.valueOf(41));
        require(transferred.getUsuario_jornada() == destination,
                "Former-club training must be denied unless both clubs opt in");
        origin.setCompartir_entrenamiento_traspasados(true);
        require(transferred.getUsuario_jornada() == destination,
                "The destination club must also opt in before using former-club training");
        destination.setCompartir_entrenamiento_traspasados(true);
        require(transferred.getUsuario_jornada() == origin,
                "A pre-transfer snapshot must use the origin account's training after bilateral opt-in");

        // The boundary and former account must be propagated to every historical snapshot.
        Jugador previous = new Jugador();
        previous.setPid(Integer.valueOf(9001));
        previous.setUsuario(destination);
        previous.setJornada(Integer.valueOf(41));
        transferred.setJornada(Integer.valueOf(42));
        transferred.setOriginal(previous);
        transferred.setUsuario2(origin);
        require(Integer.valueOf(42).equals(previous.getJornada_traspaso()),
                "Attaching history must propagate the transfer boundary");
        require(previous.getUsuario2() == origin,
                "Attaching history must propagate the former-club account");
        require(previous.getUsuario_jornada() == origin,
                "A historical snapshot before the boundary must resolve to the origin account");

        transferred.setJornada_traspaso(null);
        require(previous.getUsuario_jornada() == destination,
                "Clearing the boundary must also clear it from historical snapshots");
        transferred.setJornada_traspaso(Integer.valueOf(42));
        require(previous.getUsuario_jornada() == origin,
                "Restoring the boundary must restore origin ownership on historical snapshots");

        transferred.setJornada(Integer.valueOf(42));
        require(transferred.getUsuario_jornada() == destination,
                "The transfer boundary round must use the destination account");
        transferred.setJornada_traspaso(null);
        transferred.setJornada(Integer.valueOf(41));
        require(transferred.getUsuario_jornada() == destination,
                "An unresolved transfer boundary must not infer origin ownership");
        transferred.setJornada_traspaso(Integer.valueOf(42));
        origin.setCompartir_entrenamiento_traspasados(false);
        require(transferred.getUsuario_jornada() == destination,
                "Disabling the former club's preference must immediately revoke access");
        origin.setCompartir_entrenamiento_traspasados(true);
        destination.setCompartir_entrenamiento_traspasados(false);
        require(transferred.getUsuario_jornada() == destination,
                "Disabling the destination club's preference must immediately revoke access");
        destination.setCompartir_entrenamiento_traspasados(true);
        transferred.setJornada(null);
        require(transferred.getUsuario_jornada() == destination,
                "A missing snapshot round must fail closed to the destination account");
        transferred.setJornada(Integer.valueOf(41));
        transferred.setPid(null);
        require(transferred.getUsuario_jornada() == destination,
                "A missing player ID must not be treated as a test player");

        // PID 0 is the test player and deliberately uses its auxiliary user
        // independently of both clubs' sharing preferences and the transfer boundary.
        origin.setCompartir_entrenamiento_traspasados(false);
        destination.setCompartir_entrenamiento_traspasados(false);
        transferred.setPid(Integer.valueOf(0));
        transferred.setJornada_traspaso(Integer.valueOf(42));
        transferred.setJornada(Integer.valueOf(42));
        require(transferred.getUsuario_jornada() == origin,
                "The test player must continue using its auxiliary training account");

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

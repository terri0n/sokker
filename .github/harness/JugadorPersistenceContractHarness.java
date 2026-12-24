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

        com.formulamanager.sokker.entity.Usuario playerOwner =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(501), "PlayerOwner");
        Jugador clubless = new Jugador(Integer.valueOf(9401), "Clubless", Integer.valueOf(20),
                Integer.valueOf(1000), null, playerOwner);
        clubless.setPais(Integer.valueOf(56));
        clubless.setJornada(Integer.valueOf(1220));
        List<String> serializedClubless = Arrays.asList(clubless.serializar(true).split(",", -1));
        Jugador restoredClubless = new Jugador(Integer.valueOf(9401), serializedClubless, true,
                null, null, playerOwner, null, null);
        require(restoredClubless.getTid() == null,
                "A missing player TID must survive legacy serialization and parsing");

        Jugador formerOwner = new Jugador();
        formerOwner.setUsuario2Login("former-account");
        require("former-account".equals(formerOwner.getUsuario2Login()),
                "Former-owner login must survive when the account object is unavailable");
        Jugador copiedFormerOwner = new Jugador(formerOwner);
        require("former-account".equals(copiedFormerOwner.getUsuario2Login()),
                "Copying a player must retain its unresolved former-owner login");
        formerOwner.setUsuario2(originForLoginTest());
        require("origin".equals(formerOwner.getUsuario2Login()),
                "Setting the former-owner account must synchronize its login");
        formerOwner.setUsuario2(null);
        require(formerOwner.getUsuario2Login() == null,
                "Clearing the former-owner account must clear its login reference");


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

        // Transfer metadata is local to the tenure root. A snapshot linked from
        // another club already carries its own owner and must remain independent.
        Jugador historicalSnapshot = new Jugador();
        historicalSnapshot.setPid(Integer.valueOf(9001));
        historicalSnapshot.setUsuario(origin);
        historicalSnapshot.setJornada(Integer.valueOf(41));
        transferred.setJornada(Integer.valueOf(42));
        transferred.setOriginalCompartido(historicalSnapshot);
        require(transferred.isOriginalCompartido(),
                "A former-club history link must be marked as external and read-only");
        transferred.setUsuario2(origin);
        require(historicalSnapshot.getJornada_traspaso() == null,
                "Attaching former-club history must not propagate the destination boundary");
        require(historicalSnapshot.getUsuario2() == null,
                "Attaching former-club history must not overwrite its owner metadata");
        require(historicalSnapshot.getUsuario_jornada() == origin,
                "A shared historical snapshot must retain the origin account as its owner");

        transferred.setJornada_traspaso(null);
        require(historicalSnapshot.getUsuario_jornada() == origin,
                "Clearing the destination boundary must not change former-club ownership");
        transferred.setJornada_traspaso(Integer.valueOf(42));
        require(historicalSnapshot.getUsuario_jornada() == origin,
                "Restoring the destination boundary must not change former-club ownership");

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

        Jugador testRoot = new Jugador();
        testRoot.setPid(Integer.valueOf(0));
        testRoot.setUsuario(destination);
        Jugador testSnapshot = new Jugador();
        testSnapshot.setPid(Integer.valueOf(0));
        testSnapshot.setUsuario(destination);
        testRoot.setOriginal(testSnapshot);
        testRoot.setUsuario2(origin);
        require(testSnapshot.getUsuario_jornada() == origin,
                "Test-player snapshots must retain the auxiliary account across the chain");
        Jugador laterTestSnapshot = new Jugador();
        laterTestSnapshot.setPid(Integer.valueOf(0));
        laterTestSnapshot.setUsuario(destination);
        testRoot.setOriginal(laterTestSnapshot);
        require(laterTestSnapshot.getUsuario2() == origin,
                "New test-player snapshots must inherit the auxiliary account");

        verifyFormerClubTrainingUsesItsOwnConfiguration();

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

    private static com.formulamanager.sokker.entity.Usuario originForLoginTest() {
        com.formulamanager.sokker.entity.Usuario user =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(998), "Origin");
        user.setLogin("origin");
        return user;
    }

    private static void verifyFormerClubTrainingUsesItsOwnConfiguration() {
        com.formulamanager.sokker.entity.Usuario origin =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(301), "TrainingOrigin");
        com.formulamanager.sokker.entity.Usuario destination =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(302), "TrainingDestination");
        origin.setCompartir_entrenamiento_traspasados(true);
        destination.setCompartir_entrenamiento_traspasados(true);
        origin.setFactor_edad(1.1f);
        origin.setFactor_edad_rapidez(1.1f);
        origin.setFactor_habilidad(1.3f);
        origin.setFactor_talento(1.1f);
        origin.setFactor_rapidez(0.9f);
        destination.setFactor_edad(1.2f);
        destination.setFactor_edad_rapidez(1.2f);
        destination.setFactor_habilidad(1.4f);
        destination.setFactor_talento(1.2f);
        destination.setFactor_rapidez(1.1f);

        Jugador current = new Jugador();
        current.setPid(Integer.valueOf(9301));
        current.setUsuario(destination);
        current.setUsuario2(origin);
        current.setJornada_traspaso(Integer.valueOf(42));
        current.setJornada(Integer.valueOf(42));
        current.setEdad(Integer.valueOf(17));

        Jugador previous = new Jugador();
        previous.setPid(Integer.valueOf(9301));
        previous.setUsuario(origin);
        previous.setJornada(Integer.valueOf(41));
        previous.setEdad(Integer.valueOf(16));
        current.setOriginalCompartido(previous);

        Jugador.Entrenamiento block = current.new Entrenamiento(10);
        block.jornadas.add(previous);
        block.puntos_entrenamiento.add(Float.valueOf(1f));
        block.jornadas.add(current);
        block.puntos_entrenamiento.add(Float.valueOf(1f));

        float ageScaled = block.getPuntos(18, com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Rapidez);
        requireClose(ageScaled, (float)(Math.pow(1.1d, 2) + 1.2d), 0.0001f,
                "Historical age scaling must use the training-source account for each snapshot");

        com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO pace =
                com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Rapidez;
        float normalized = block.getPuntos(pace, true);
        double originNormalized = Math.pow(origin.getFactor_edad(pace), 0)
                * Math.pow(origin.getFactor_habilidad(), -(10 - pace.getFactor(origin)))
                / (Jugador.FACTOR_TALENTO * origin.getFactor_talento());
        double destinationNormalized = Math.pow(destination.getFactor_edad(pace), -1)
                * Math.pow(destination.getFactor_habilidad(), -(10 - pace.getFactor(destination)))
                / (Jugador.FACTOR_TALENTO * destination.getFactor_talento());
        requireClose(normalized, (float)(originNormalized + destinationNormalized), 0.0001f,
                "Talent normalization must use each snapshot's training-source factors");

        int newTrainingRound = com.formulamanager.sokker.bo.AsistenteBO.JORNADA_NUEVO_ENTRENO;
        com.formulamanager.sokker.entity.Usuario originNew =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(303), "OriginNew");
        com.formulamanager.sokker.entity.Usuario destinationNew =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(304), "DestinationNew");
        originNew.setCompartir_entrenamiento_traspasados(true);
        destinationNew.setCompartir_entrenamiento_traspasados(true);
        originNew.setFactor_residual(0.5f);
        originNew.setFactor_formacion(0.25f);
        destinationNew.setFactor_residual(0f);
        destinationNew.setFactor_formacion(1f);
        Jugador originNewCoach = new Jugador();
        originNewCoach.setRapidez(Integer.valueOf(8));
        Jugador destinationNewCoach = new Jugador();
        destinationNewCoach.setRapidez(Integer.valueOf(16));
        originNew.getEntrenador_principal().put(Integer.valueOf(newTrainingRound), originNewCoach);
        destinationNew.getEntrenador_principal().put(Integer.valueOf(newTrainingRound), destinationNewCoach);
        originNew.getNivel_asistentes().put(Integer.valueOf(newTrainingRound), new java.math.BigDecimal("10.00"));
        destinationNew.getNivel_asistentes().put(Integer.valueOf(newTrainingRound), new java.math.BigDecimal("16.25"));

        Jugador newFormat = new Jugador();
        newFormat.setPid(Integer.valueOf(9302));
        newFormat.setUsuario(destinationNew);
        newFormat.setUsuario2(originNew);
        newFormat.setJornada(Integer.valueOf(newTrainingRound));
        newFormat.setJornada_traspaso(Integer.valueOf(newTrainingRound + 1));
        newFormat.setMinutos(Float.valueOf(100f));
        require(newFormat.getUsuario_jornada() == originNew,
                "The new-format test snapshot must resolve to the former club");
        requireClose(newFormat.getNivel_asistentes(newTrainingRound).floatValue(), 10f, 0.001f,
                "The former club's assistant level must be resolved for the historical round");
        float coachFactor = (8f + 0.5f) / 16.5f;
        float assistantFactor = new java.math.BigDecimal("10.00").divide(new java.math.BigDecimal("16.25"), java.math.RoundingMode.HALF_UP).floatValue();
        float expectedNew = 100f * coachFactor * 0.25f * (1f - 0.5f)
                + 100f * (0.5f * (coachFactor + assistantFactor) / 2f);
        requireClose(newFormat.getMinutos_entrenamiento(pace), expectedNew, 0.001f,
                "New-format coach, assistant, residual and formation settings must come from the former club");

        com.formulamanager.sokker.entity.Usuario originOld =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(305), "OriginOld");
        com.formulamanager.sokker.entity.Usuario destinationOld =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(306), "DestinationOld");
        originOld.setCompartir_entrenamiento_traspasados(true);
        destinationOld.setCompartir_entrenamiento_traspasados(true);
        int oldRound = newTrainingRound - 1;
        originOld.setFactor_residual(0.5f);
        destinationOld.setFactor_residual(0f);
        Jugador originOldCoach = new Jugador();
        originOldCoach.setDefensa(Integer.valueOf(8));
        Jugador destinationOldCoach = new Jugador();
        destinationOldCoach.setDefensa(Integer.valueOf(16));
        originOld.getEntrenador_principal().put(Integer.valueOf(oldRound), originOldCoach);
        destinationOld.getEntrenador_principal().put(Integer.valueOf(oldRound), destinationOldCoach);
        originOld.getNivel_asistentes().put(Integer.valueOf(oldRound), new java.math.BigDecimal("10.00"));
        destinationOld.getNivel_asistentes().put(Integer.valueOf(oldRound), new java.math.BigDecimal("16.25"));
        originOld.getTipo_entrenamiento(0).put(Integer.valueOf(oldRound),
                com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Rapidez);
        destinationOld.getTipo_entrenamiento(0).put(Integer.valueOf(oldRound),
                com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Defensa);
        originOld.getDemarcacion().put(Integer.valueOf(oldRound), Jugador.DEMARCACION.GK);
        destinationOld.getDemarcacion().put(Integer.valueOf(oldRound), Jugador.DEMARCACION.DEF);

        Jugador oldFormat = new Jugador();
        oldFormat.setPid(Integer.valueOf(9303));
        oldFormat.setUsuario(destinationOld);
        oldFormat.setUsuario2(originOld);
        oldFormat.setJornada(Integer.valueOf(oldRound));
        oldFormat.setJornada_traspaso(Integer.valueOf(newTrainingRound));
        oldFormat.setMinutos(Float.valueOf(100f));
        oldFormat.setDemarcacion_entrenamiento(Jugador.DEMARCACION.DEF);
        float oldResidualFactor = 0.5f * 10f * (coachFactor + assistantFactor) / 2f;
        float oldExpected = 100f * oldResidualFactor / 9.45f;
        requireClose(oldFormat.getMinutos_entrenamiento(
                com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Defensa), oldExpected, 0.001f,
                "Old-format training type and residual factor must come from the former club");
    }

    private static void requireClose(float actual, float expected, float tolerance, String message) {
        if (Float.isNaN(actual) || Math.abs(actual - expected) > tolerance) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

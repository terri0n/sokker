package com.formulamanager.sokker.bo;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqlitePersistence;

/** Regression coverage for rehydrating seller references from stable TIDs during team refresh. */
public final class TransferSellerContextHarness {
    public static void main(String[] args) throws Exception {
        File assistantRoot = Files.createTempDirectory("sa-seller-context-").toFile();
        File factorxRoot = Files.createTempDirectory("sa-seller-context-factorx-").toFile();
        try {
            SqlitePersistence.initialize(assistantRoot, factorxRoot);
            Usuario destination = user(5588, "destination-context", "Destination");
            Usuario seller = user(5661, "seller-context", "Seller");
            Usuario otherSeller = user(5000, "other-seller-context", "Other Seller");
            UsuarioBO.grabar_usuario(destination);
            UsuarioBO.grabar_usuario(seller);
            UsuarioBO.grabar_usuario(otherSeller);
            // Multiple SA accounts may point to the same Sokker club. The
            // account selected by the stable DAO ordering must be used.
            Usuario duplicateSeller = user(5661, "seller-context-duplicate", "Seller duplicate");
            UsuarioBO.grabar_usuario(duplicateSeller);
            // Make the DAO's updated_at ordering deterministic instead of relying on
            // the millisecond timing of the fixture setup above.
            UsuarioBO.restaurar_ultima_actualizacion("seller-context", 200L);
            UsuarioBO.restaurar_ultima_actualizacion("seller-context-duplicate", 100L);

            List<Jugador> current = new ArrayList<Jugador>();
            current.add(player(destination, 101));
            Jugador serializedReference = player(destination, 102);
            serializedReference.setUsuario2(otherSeller); // stale reference: persisted TID wins
            current.add(serializedReference);
            Jugador unavailableSeller = player(destination, 103);
            unavailableSeller.setUsuario2(otherSeller); // must not survive if TID 9999 is unavailable
            current.add(unavailableSeller);
            Jugador validSerializedReference = player(destination, 106);
            validSerializedReference.setUsuario2(seller);
            current.add(validSerializedReference);

            List<Jugador> historical = new ArrayList<Jugador>();
            historical.add(player(destination, 104));

            Map<Integer, Integer> sellerTids = new HashMap<Integer, Integer>();
            sellerTids.put(Integer.valueOf(101), Integer.valueOf(5661));
            sellerTids.put(Integer.valueOf(102), Integer.valueOf(5661));
            sellerTids.put(Integer.valueOf(103), Integer.valueOf(9999));
            sellerTids.put(Integer.valueOf(104), Integer.valueOf(5000));
            sellerTids.put(Integer.valueOf(106), Integer.valueOf(5661));

            AsistenteBO.restaurar_cuentas_vendedoras(current, historical, sellerTids);

            require(current.get(0).getUsuario2() != null
                    && Integer.valueOf(5661).equals(current.get(0).getUsuario2().getTid())
                    && "seller-context".equals(current.get(0).getUsuario2().getLogin()),
                    "The most recently updated seller account must be restored when the club has multiple SA accounts");
            require(current.get(1).getUsuario2() != null
                    && Integer.valueOf(5661).equals(current.get(1).getUsuario2().getTid()),
                    "A stale serialized seller reference must be replaced by the persisted seller TID");
            require(current.get(2).getUsuario2() == null,
                    "An unavailable seller account must clear a stale reference without losing its stable TID");
            require(current.get(3).getUsuario2() == seller,
                    "A serialized seller reference matching the persisted TID must be preserved");
            require(historical.get(0).getUsuario2() != null
                    && Integer.valueOf(5000).equals(historical.get(0).getUsuario2().getTid()),
                    "Archived player seller reference was not restored from stable seller TID");

            // The map used to persist the update may already contain the new
            // transfer seller. Existing archived roots must be restored from
            // the pre-update provenance snapshot instead.
            Jugador oldTenureRoot = player(destination, 107);
            Map<Integer, Integer> persistedBeforeUpdate = new HashMap<Integer, Integer>();
            persistedBeforeUpdate.put(Integer.valueOf(107), Integer.valueOf(5661));
            Map<Integer, Integer> pendingAfterTransfer = new HashMap<Integer, Integer>(persistedBeforeUpdate);
            pendingAfterTransfer.put(Integer.valueOf(107), Integer.valueOf(5000));
            AsistenteBO.restaurar_cuentas_vendedoras(
                    Arrays.asList(oldTenureRoot), null, persistedBeforeUpdate);
            require(oldTenureRoot.getUsuario2() != null
                            && Integer.valueOf(5661).equals(oldTenureRoot.getUsuario2().getTid())
                            && Integer.valueOf(5000).equals(pendingAfterTransfer.get(Integer.valueOf(107))),
                    "Restoring an archived root must use pre-update provenance, not the incoming seller");

            // A -> B -> A is a valid traversal when each repeated account
            // selects an older tenure; a non-decreasing boundary is a real cycle.
            Map<Integer, Integer> visited = new HashMap<Integer, Integer>();
            visited.put(Integer.valueOf(5588), Integer.valueOf(200));
            AsistenteBO.registrar_etapa_visitada(visited, Integer.valueOf(5661), Integer.valueOf(150), 101);
            AsistenteBO.registrar_etapa_visitada(visited, Integer.valueOf(5588), Integer.valueOf(100), 101);
            require(Integer.valueOf(100).equals(visited.get(Integer.valueOf(5588))),
                    "A -> B -> A was not accepted as an older club tenure");
            boolean nonChronologicalCycleRejected = false;
            try {
                AsistenteBO.registrar_etapa_visitada(visited, Integer.valueOf(5588), Integer.valueOf(120), 101);
            } catch (java.io.IOException expected) {
                nonChronologicalCycleRejected = true;
            }
            require(nonChronologicalCycleRejected,
                    "A repeated club tenure without a strictly older boundary was not rejected");

            Jugador returnedPlayer = player(destination, 105);
            returnedPlayer.setJornada(Integer.valueOf(1223));
            returnedPlayer.setJornada_traspaso(Integer.valueOf(1223));
            Jugador archivedPlayer = player(destination, 105);
            archivedPlayer.setJornada(Integer.valueOf(1222));
            archivedPlayer.setUsuario2(seller);
            archivedPlayer.setJornada_traspaso(Integer.valueOf(1100));
            Jugador returnedCombined = AsistenteBO.combinar_jugadores(returnedPlayer, archivedPlayer);
            require(returnedCombined.getUsuario2() == null
                            && returnedCombined.getOriginal() != null
                            && returnedCombined.getOriginal().getUsuario2() == seller
                            && Integer.valueOf(1100).equals(returnedCombined.getOriginal().getJornada_traspaso()),
                    "A new tenure without a configured seller must not overwrite the previous tenure's provenance");

            Jugador rejoined = player(destination, 105);
            rejoined.setJornada(Integer.valueOf(200));
            rejoined.setUsuario2(seller);
            rejoined.setJornada_traspaso(Integer.valueOf(150));
            rejoined.setCondicion(Integer.valueOf(5));
            rejoined.setOriginal(player(destination, 105));
            rejoined.getOriginal().setJornada(Integer.valueOf(190));
            Jugador archivedTenure = player(destination, 105);
            archivedTenure.setJornada(Integer.valueOf(100));
            archivedTenure.setOriginal(player(destination, 105));
            archivedTenure.getOriginal().setJornada(Integer.valueOf(90));
            archivedTenure.setColor("#123456");
            archivedTenure.setDestacar(true);
            archivedTenure.setTalento(Double.valueOf(1.25d));
            archivedTenure.setNotas("Notas del club anterior");
            Jugador combinedRejoined = AsistenteBO.combinar_jugadores(rejoined, archivedTenure);
            require(Integer.valueOf(190).equals(combinedRejoined.getOriginal().getJornada())
                            && Integer.valueOf(100).equals(combinedRejoined.getOriginal().getOriginal().getJornada())
                            && Integer.valueOf(90).equals(combinedRejoined.getOriginal().getOriginal().getOriginal().getJornada())
                            && combinedRejoined.getOriginal().getOriginal().getOriginal().getOriginal() == null,
                    "Combining a returned player must preserve both tenures without fabricating snapshots in the gap");
            require(Integer.valueOf(5588).equals(combinedRejoined.getOriginal().getOriginal().getUsuario_jornada().getTid())
                            && Integer.valueOf(5588).equals(combinedRejoined.getOriginal().getOriginal().getOriginal().getUsuario_jornada().getTid()),
                    "The earlier A tenure must retain A's training context instead of inheriting the new seller B");
            AsistenteBO.copiar_configuracion_personal_jugador(rejoined, archivedTenure);
            require("#123456".equals(rejoined.getColor()) && rejoined.isDestacar()
                            && Double.valueOf(1.25d).equals(rejoined.getTalento())
                            && rejoined.getNotas().contains("Notas del club anterior"),
                    "Reactivating an archived player must retain club-specific annotations");
        } finally {
            SqlitePersistence.shutdown();
            delete(assistantRoot);
            delete(factorxRoot);
        }
        System.out.println("TransferSellerContextHarness: OK");
    }

    private static Usuario user(int tid, String login, String team) {
        Usuario user = new Usuario(Integer.valueOf(tid), team);
        user.setLogin(login);
        user.setPassword("test");
        user.setCountryID(Integer.valueOf(34));
        user.setJornada(Integer.valueOf(1222));
        user.setIntentos_fallidos(Integer.valueOf(0));
        return user;
    }

    private static Jugador player(Usuario owner, int pid) {
        Jugador player = new Jugador(Integer.valueOf(pid), "Player " + pid, Integer.valueOf(16),
                Integer.valueOf(1000), owner.getTid(), owner);
        player.setJornada(Integer.valueOf(1222));
        player.setPais(Integer.valueOf(34));
        player.setFecha(new Date(0L));
        return player;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }
}

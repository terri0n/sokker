package com.formulamanager.sokker.dao;

import java.io.IOException;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import java.util.LinkedHashMap;
import java.util.Map;

/** Exercises the transfer-round boundary against the documented experience payload. */
public final class AsistenteTransferProvenanceHarness {
    public static void main(String[] args) throws Exception {
        AsistenteDAO.TransferProvenance saturday = AsistenteDAO.parseTransferProvenance(
                40426869, 5588, transferPayload(0));
        require(saturday != null && saturday.getSellerTid() == 5661
                && saturday.getTransferRound() == 1221,
                "A Saturday transfer must begin training with the destination in the same Sokker week");

        AsistenteDAO.TransferProvenance afterTraining = AsistenteDAO.parseTransferProvenance(
                40426869, 5588, transferPayload(5));
        require(afterTraining != null && afterTraining.getTransferRound() == 1222,
                "A transfer after Thursday training must begin with the following week");

        LinkedHashMap<String, Object> youth = new LinkedHashMap<String, Object>();
        youth.put("currentTeamFrom", map("source", "youth"));
        require(AsistenteDAO.parseTransferProvenance(40426869, 5588, youth) == null,
                "A youth promotion must not be treated as a transfer");

        LinkedHashMap<String, Object> malformed = new LinkedHashMap<String, Object>();
        malformed.put("currentTeamFrom", map("source", "transfer"));
        boolean rejected = false;
        try {
            AsistenteDAO.parseTransferProvenance(40426869, 5588, malformed);
        } catch (IOException expected) {
            rejected = true;
        }
        require(rejected, "An incomplete transfer payload must fail instead of inventing provenance");

        boolean wrongBuyerRejected = false;
        try {
            AsistenteDAO.parseTransferProvenance(40426869, 9999, transferPayload(0));
        } catch (IOException expected) {
            wrongBuyerRejected = true;
        }
        require(wrongBuyerRejected, "A transfer to a different destination must be rejected");

        Usuario destination = new Usuario(Integer.valueOf(5588), "Destination");
        Usuario seller = new Usuario(Integer.valueOf(5661), "Seller");
        destination.setCompartir_entrenamiento_traspasados(true);
        seller.setCompartir_entrenamiento_traspasados(true);
        Jugador current = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), Integer.valueOf(5588), destination);
        current.setJornada(Integer.valueOf(1221));
        current.setUsuario2(seller);
        current.setJornada_traspaso(Integer.valueOf(1221));
        Jugador previous = new Jugador(current);
        previous.setJornada(Integer.valueOf(1220));
        current.setOriginal(previous);
        require(previous.getUsuario_jornada() == seller,
                "A pre-transfer snapshot with bilateral consent must use the seller's training settings");

        seller.setCompartir_entrenamiento_traspasados(false);
        require(previous.getUsuario_jornada() == destination,
                "Revoked seller consent must deny former-club training");
        seller.setCompartir_entrenamiento_traspasados(true);
        destination.setCompartir_entrenamiento_traspasados(false);
        require(previous.getUsuario_jornada() == destination,
                "Destination consent is also required");
        destination.setCompartir_entrenamiento_traspasados(true);
        require(current.getUsuario_jornada() == destination,
                "The transfer week itself belongs to the destination club");

        java.util.Set<Integer> newPids = new java.util.HashSet<Integer>();
        newPids.add(Integer.valueOf(40426869));
        require(AsistenteDAO.requiere_historial_completo(current, newPids, true, true),
                "A newly added transferred player with bilateral consent needs a one-time full report");
        require(!AsistenteDAO.requiere_historial_completo(current,
                java.util.Collections.<Integer>emptySet(), true, true),
                "An existing player must remain on incremental report retrieval");
        require(!AsistenteDAO.requiere_historial_completo(current, newPids, true, false),
                "Former-club consent is required for a full historical report");
        require(AsistenteDAO.calcular_limite_entrenamientos(1223, 1223, Integer.valueOf(1221)) == 4,
                "Without bilateral consent, a new transfer only needs reports from the first destination week");
        require(AsistenteDAO.calcular_limite_entrenamientos(1223, 1223, null) == 1,
                "Players without transfer metadata must keep the normal incremental limit");

        Jugador newlyFetched = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), Integer.valueOf(5588), destination);
        newlyFetched.setJornada(Integer.valueOf(1221));
        Jugador merged = AsistenteBO.combinar_jugadores(newlyFetched, previous);
        require(merged.getUsuario2() == seller && Integer.valueOf(1221).equals(merged.getJornada_traspaso()),
                "Combining player snapshots must preserve transfer provenance");
    }

    private static LinkedHashMap<String, Object> transferPayload(int day) {
        LinkedHashMap<String, Object> currentTeamFrom = map("source", "transfer");
        currentTeamFrom.put("seller", map("id", 5661));
        LinkedHashMap<String, Object> lastTransfer = map("seller", map("id", 5661));
        lastTransfer.put("buyer", map("id", 5588));
        lastTransfer.put("day", map("week", 1221, "day", day));
        LinkedHashMap<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("currentTeamFrom", currentTeamFrom);
        root.put("lastTransfer", lastTransfer);
        return root;
    }

    private static LinkedHashMap<String, Object> map(Object... pairs) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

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

        AsistenteDAO.TransferProvenance thursdayBeforeTraining = AsistenteDAO.parseTransferProvenance(
                40426869, 5588, transferPayload(4));
        require(thursdayBeforeTraining != null && thursdayBeforeTraining.getTransferRound() == 1221,
                "A transfer on day 4 must still belong to the current training week");

        AsistenteDAO.TransferProvenance sunday = AsistenteDAO.parseTransferProvenance(
                40426869, 5588, transferPayload(6));
        require(sunday != null && sunday.getTransferRound() == 1222,
                "A transfer on day 6 must begin training with the following week");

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

        // A shared former-club snapshot is loaded from the seller's own
        // database and therefore carries the seller as its actual owner.
        // Transfer metadata remains local to the destination tenure root;
        // it must not be propagated into this snapshot.
        Jugador previous = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), Integer.valueOf(5661), seller);
        previous.setJornada(Integer.valueOf(1220));
        current.setOriginalCompartido(previous);
        require(current.getUsuario_jornada() == destination,
                "The transfer week itself belongs to the destination club");
        require(previous.getUsuario() == seller && previous.getUsuario_jornada() == seller,
                "A shared pre-transfer snapshot must retain the seller as its actual owner");

        Jugador newlyFetched = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), Integer.valueOf(5588), destination);
        newlyFetched.setJornada(Integer.valueOf(1221));
        newlyFetched.setUsuario2(seller);
        newlyFetched.setJornada_traspaso(Integer.valueOf(1221));
        Jugador merged = AsistenteBO.combinar_jugadores(newlyFetched, previous);
        require(merged.getUsuario2() == seller && Integer.valueOf(1221).equals(merged.getJornada_traspaso()),
                "Combining player snapshots must preserve transfer provenance");
        require(merged.getUsuario() == destination,
                "The promoted tenure root must belong to the destination club");
        require(merged.getOriginal() != null && merged.getOriginal().getUsuario() == seller,
                "Promoting the tenure root must not change the seller snapshot owner");

        // Same-round return: the current training week belongs to the buyer.
        // With no skills in the incoming payload, the old root is promoted in
        // place, but its older seller-owned snapshots remain linked unchanged.
        Jugador sameWeekPrevious = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), Integer.valueOf(5661), seller);
        sameWeekPrevious.setJornada(Integer.valueOf(1221));
        Jugador olderSellerSnapshot = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), Integer.valueOf(5661), seller);
        olderSellerSnapshot.setJornada(Integer.valueOf(1220));
        sameWeekPrevious.setOriginal(olderSellerSnapshot);
        Jugador sameWeekFetched = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), Integer.valueOf(5588), destination);
        sameWeekFetched.setJornada(Integer.valueOf(1221));
        sameWeekFetched.setUsuario2(seller);
        sameWeekFetched.setJornada_traspaso(Integer.valueOf(1221));
        Jugador sameWeekMerged = AsistenteBO.combinar_jugadores(sameWeekFetched, sameWeekPrevious);
        require(sameWeekMerged == sameWeekPrevious,
                "A same-round refresh without skills should promote the existing root in place");
        require(sameWeekMerged.getUsuario() == destination
                        && sameWeekMerged.getUsuario2() == seller
                        && Integer.valueOf(1221).equals(sameWeekMerged.getJornada_traspaso()),
                "A same-round transfer must assign destination ownership and preserve its seller boundary");
        require(sameWeekMerged.getUsuario_jornada() == destination
                        && sameWeekMerged.getOriginal().getUsuario_jornada() == seller,
                "Training ownership must switch at the boundary without changing the previous snapshot owner");
        require(sameWeekMerged.getOriginal() == olderSellerSnapshot
                        && sameWeekMerged.getOriginal().getUsuario() == seller,
                "Promoting a same-round root must retain older seller snapshots without changing ownership");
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

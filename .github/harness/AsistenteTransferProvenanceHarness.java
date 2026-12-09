package com.formulamanager.sokker.dao;

import java.io.IOException;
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

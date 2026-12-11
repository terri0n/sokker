package com.formulamanager.sokker.dao;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class TrainingSaleStatusHarness {
    private TrainingSaleStatusHarness() {}

    public static void main(String[] args) throws Exception {
        parsesListedAndUnlistedPlayers();
        rejectsIncompleteRoster();
        System.out.println("TrainingSaleStatusHarness: OK");
    }

    private static void parsesListedAndUnlistedPlayers() throws Exception {
        LinkedHashMap<String, Object> listed = new LinkedHashMap<String, Object>();
        listed.put("id", Integer.valueOf(101));
        LinkedHashMap<String, Object> transfer = new LinkedHashMap<String, Object>();
        LinkedHashMap<String, Object> deadline = new LinkedHashMap<String, Object>();
        deadline.put("date", "2026-12-11");
        transfer.put("deadline", deadline);
        listed.put("transfer", transfer);

        LinkedHashMap<String, Object> unlisted = new LinkedHashMap<String, Object>();
        unlisted.put("id", Integer.valueOf(102));
        unlisted.put("transfer", null);

        List<LinkedHashMap<String, Object>> players = new ArrayList<LinkedHashMap<String, Object>>();
        players.add(listed);
        players.add(unlisted);
        LinkedHashMap<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("players", players);

        Map<Integer, Integer> result = AsistenteDAO.parseEstadosVenta(payload);
        require(result.containsKey(Integer.valueOf(101))
                        && Integer.valueOf(1).equals(result.get(Integer.valueOf(101))),
                "A player with transfer.deadline.date must be marked for sale");
        require(result.containsKey(Integer.valueOf(102)) && result.get(Integer.valueOf(102)) == null,
                "A player without a transfer deadline must remain unlisted");

        LinkedHashMap<String, Object> incomplete = new LinkedHashMap<String, Object>();
        incomplete.put("id", Integer.valueOf(103));
        List<LinkedHashMap<String, Object>> incompletePlayers = new ArrayList<LinkedHashMap<String, Object>>();
        incompletePlayers.add(incomplete);
        LinkedHashMap<String, Object> incompletePayload = new LinkedHashMap<String, Object>();
        incompletePayload.put("players", incompletePlayers);
        boolean missingTransferRejected = false;
        try {
            AsistenteDAO.parseEstadosVenta(incompletePayload);
        } catch (IOException expected) {
            missingTransferRejected = true;
        }
        require(missingTransferRejected,
                "A missing transfer field must not be interpreted as an unlisted player");
    }

    private static void rejectsIncompleteRoster() throws Exception {
        boolean rejected = false;
        try {
            AsistenteDAO.parseEstadosVenta(new LinkedHashMap<String, Object>());
        } catch (IOException expected) {
            rejected = true;
        }
        require(rejected, "An incomplete player collection must not silently clear sale status");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

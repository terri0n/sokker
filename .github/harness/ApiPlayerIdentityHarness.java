package com.formulamanager.sokker.dao;

import java.io.IOException;
import java.util.LinkedHashMap;

import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;

public final class ApiPlayerIdentityHarness {
    private ApiPlayerIdentityHarness() {}

    public static void main(String[] args) throws Exception {
        rosterTidMustOverridePlayerPayload();
        unknownNtClubTidMustRemainZero();
        formerRosterTidIsOnlyAFallback();
        requestedPidMustOverridePayloadId();
        missingClubTidOutsideNtMustBeOptional();
        negativeClubTidMustRemainInvalid();
    }

    private static void rosterTidMustOverridePlayerPayload() throws IOException {
        Usuario account = new Usuario(Integer.valueOf(18639), "Test club");
        Integer actual = AsistenteDAO.requirePlayerClubTid(Integer.valueOf(0), Integer.valueOf(40445726),
                "/api/player/{pid}", account, Integer.valueOf(18639), false);
        require(Integer.valueOf(18639).equals(actual),
                "A roster-scoped player must use the requested club TID instead of info.team.id=0");

        actual = AsistenteDAO.requirePlayerClubTid(Integer.valueOf(99999), Integer.valueOf(40445726),
                "/api/player/{pid}", account, Integer.valueOf(18639), false);
        require(Integer.valueOf(18639).equals(actual),
                "A roster-scoped player must not inherit a different TID from the player payload");
    }

    private static void unknownNtClubTidMustRemainZero() throws IOException {
        Usuario account = new Usuario(Integer.valueOf(10), "Test NT");
        Integer actual = AsistenteDAO.requirePlayerClubTid(Integer.valueOf(0), Integer.valueOf(40445726),
                "/api/player/{pid}", account, null, false);
        require(Integer.valueOf(0).equals(actual),
                "An unknown club TID in an NT dataset must remain zero, not become the selection TID");
    }

    private static void formerRosterTidIsOnlyAFallback() throws IOException {
        Usuario account = new Usuario(Integer.valueOf(18639), "Test club");
        Integer fallback = AsistenteDAO.requirePlayerClubTid(Integer.valueOf(0), Integer.valueOf(40445726),
                "/api/player/{pid}", account, Integer.valueOf(18639), true);
        require(Integer.valueOf(18639).equals(fallback),
                "A former roster player with info.team.id=0 must retain its known dataset club TID");

        Integer current = AsistenteDAO.requirePlayerClubTid(Integer.valueOf(99999), Integer.valueOf(40445726),
                "/api/player/{pid}", account, Integer.valueOf(18639), true);
        require(Integer.valueOf(99999).equals(current),
                "A positive current club TID from Sokker must be preserved for a former roster player");
    }

    private static void requestedPidMustOverridePayloadId() throws IOException {
        LinkedHashMap<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("id", Integer.valueOf(11111111));

        LinkedHashMap<String, Object> info = new LinkedHashMap<String, Object>();
        root.put("info", info);
        LinkedHashMap<String, Object> name = new LinkedHashMap<String, Object>();
        name.put("full", "Test Player");
        info.put("name", name);
        LinkedHashMap<String, Object> characteristics = new LinkedHashMap<String, Object>();
        characteristics.put("age", Integer.valueOf(20));
        info.put("characteristics", characteristics);
        LinkedHashMap<String, Object> value = new LinkedHashMap<String, Object>();
        value.put("value", Integer.valueOf(1000));
        info.put("value", value);
        LinkedHashMap<String, Object> team = new LinkedHashMap<String, Object>();
        team.put("id", Integer.valueOf(0));
        info.put("team", team);

        Usuario account = new Usuario(Integer.valueOf(10), "Test NT");
        Jugador player = AsistenteDAO.leer_jugador(Integer.valueOf(40445726), true, 1200,
                false, account, root);
        require(Integer.valueOf(40445726).equals(player.getPid()),
                "The requested /api/player/{pid} PID must be the persisted player identity");
        require(Integer.valueOf(0).equals(player.getTid()),
                "The unknown NT club TID must not be replaced by the NT dataset TID");

        info.remove("team");
        Jugador withoutClub = AsistenteDAO.leer_jugador(Integer.valueOf(40445726), false, 1200,
                false, account, root);
        require(withoutClub.getTid() == null,
                "A player payload without info.team.id must still be parsed successfully");
    }

    private static void missingClubTidOutsideNtMustBeOptional() throws IOException {
        Integer missing = AsistenteDAO.requirePlayerClubTid(null, Integer.valueOf(40445726),
                "/api/player/{pid}", new Usuario(Integer.valueOf(18639), "Test club"), null, false);
        require(missing == null, "A missing player club TID must remain optional outside NT datasets");

        Integer unknown = AsistenteDAO.requirePlayerClubTid(Integer.valueOf(0), Integer.valueOf(40445726),
                "/api/player/{pid}", new Usuario(Integer.valueOf(18639), "Test club"), null, false);
        require(Integer.valueOf(0).equals(unknown),
                "An unknown player club TID must be accepted outside NT datasets too");
    }

    private static void negativeClubTidMustRemainInvalid() {
        try {
            AsistenteDAO.requirePlayerClubTid(Integer.valueOf(-1), Integer.valueOf(40445726),
                    "/api/player/{pid}", new Usuario(Integer.valueOf(18639), "Test club"), null, false);
            throw new AssertionError("A negative player club TID must remain invalid");
        } catch (IOException expected) {
            // Negative IDs are malformed; only null and zero represent unknown.
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

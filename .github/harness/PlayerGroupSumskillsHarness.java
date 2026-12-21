package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.GrupoJugador;
import com.formulamanager.sokker.entity.Jugador;

/** Verifies custom group weights, persistence and the live sumskill calculation. */
public final class PlayerGroupSumskillsHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("player-group-sumskills-").toFile();
        try {
            SqlitePersistence.initialize(new File(root, "asistente"), new File(root, "factorx"));

            GrupoJugador created = GrupoJugadorDAO.crearGrupo(500, "Custom sumskills");
            require(created.getSumskillRapidez() == 100 && created.getSumskillTecnica() == 100
                    && created.getSumskillPases() == 100 && created.getSumskillPorteria() == 100
                    && created.getSumskillDefensa() == 100 && created.getSumskillCreacion() == 100
                    && created.getSumskillAnotacion() == 100,
                    "New custom groups must start with neutral 100% weights");

            GrupoJugadorDAO.actualizarSumskills(500, created.getId(), 200, 150, 125, 0, 300, 75, 250);
            List<GrupoJugador> groups = GrupoJugadorDAO.obtenerGrupos(500);
            GrupoJugador saved = null;
            for (GrupoJugador group : groups) {
                if (group.getId() == created.getId()) saved = group;
            }
            require(saved != null, "The updated custom group could not be reloaded");
            require(saved.getSumskillRapidez() == 200 && saved.getSumskillTecnica() == 150
                    && saved.getSumskillPases() == 125 && saved.getSumskillPorteria() == 0
                    && saved.getSumskillDefensa() == 300 && saved.getSumskillCreacion() == 75
                    && saved.getSumskillAnotacion() == 250,
                    "The seven custom weights did not survive the SQLite round-trip");

            Jugador player = new Jugador();
            player.setRapidez(10);
            player.setTecnica(10);
            player.setPases(10);
            player.setPorteria(10);
            player.setDefensa(10);
            player.setCreacion(10);
            player.setAnotacion(10);
            player.setGrupoJugador(saved);
            require(player.getSuma_habilidades().intValue() == 110,
                    "The player's sumskill did not use its custom group's weights");

            boolean outOfRangeRejected = false;
            try {
                GrupoJugadorDAO.actualizarSumskills(500, created.getId(), 1001, 100, 100, 100, 100, 100, 100);
            } catch (IllegalArgumentException expected) {
                outOfRangeRejected = true;
            }
            require(outOfRangeRejected, "Out-of-range custom weights must be rejected");
            System.out.println("PlayerGroupSumskillsHarness: OK");
        } finally {
            delete(root);
        }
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

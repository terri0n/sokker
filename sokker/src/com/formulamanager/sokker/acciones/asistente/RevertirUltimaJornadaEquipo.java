package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.FlashMessage;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamRoundRepairDAO;

/** Explicit admin-only rollback of the latest round for the active def_tid. */
@WebServlet("/asistente/revertir_ultima_jornada_equipo")
public class RevertirUltimaJornadaEquipo extends SERVLET_ASISTENTE {
    private static final long serialVersionUID = 1L;

    @Override
    protected void execute(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        final String destination = "/asistente";
        if (!admin(request)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        if (!"1".equals(request.getParameter("confirmar"))) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        Usuario usuario = getUsuario(request);
        if (usuario == null || usuario.getDef_tid() == null || usuario.getDef_tid().intValue() <= 0) {
            FlashMessage.error(request, destination, "No se pudo identificar el equipo seleccionado.");
            response.sendRedirect(request.getContextPath() + destination);
            return;
        }

        int tid = usuario.getDef_tid().intValue();
        try {
            java.io.File databaseFile = SqlitePersistence.getAsistenteDatabaseFile();
            if (databaseFile == null) throw new IOException("SQLite Asistente no está configurado.");
            TeamRoundRepairDAO repair = new TeamRoundRepairDAO(new SqliteDatabase(databaseFile, true));
            int expectedRound;
            try {
                expectedRound = Integer.parseInt(request.getParameter("expected_round"));
            } catch (Exception invalidRound) {
                throw new IOException("La confirmación no contiene una jornada válida.", invalidRound);
            }
            TeamRoundRepairDAO.Result result = repair.revertLatestRound(tid, expectedRound);

            // Keep the current in-memory session aligned with the persisted account.
            Integer sessionRound = usuario.getDef_jornada();
            if (sessionRound != null)
                usuario.setDef_jornada(Math.min(sessionRound.intValue(), result.getNewRound()));
            FlashMessage.successText(request, destination,
                    "Equipo " + tid + ": eliminada la jornada global " + result.getRemovedRound()
                    + " (" + result.getRemovedSnapshots() + " snapshots); "
                    + result.getAffectedAccounts() + " cuentas del contexto procesadas. "
                    + "El marcador de actualización no se ha adelantado en cuentas que ya iban retrasadas. "
                    + "Backup creado antes de la operación.");
            try {
                _log(request, "Revertida jornada " + result.getRemovedRound() + " del tid " + tid
                        + "; cuentas=" + result.getAffectedAccounts()
                        + "; snapshots=" + result.getRemovedSnapshots());
            } catch (IOException logError) {
                logError.printStackTrace();
            }
        } catch (Exception e) {
            e.printStackTrace();
            FlashMessage.error(request, destination, "No se pudo revertir la última jornada del equipo "
                    + tid + ": " + e.getMessage());
            try { _log(request, "ERROR al revertir última jornada del tid " + tid + ": " + e); }
            catch (IOException ignored) {}
        }
        response.sendRedirect(request.getContextPath() + destination);
    }
}

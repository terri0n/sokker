package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.FlashMessage;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.GrupoJugador;
import com.formulamanager.sokker.entity.Usuario;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;

/**
 * Changes the Assistant display group of one or more players.
 * Display labels are persisted independently from the player snapshots.
 */
@WebServlet("/asistente/cambiar_demarcacion")
public class Cambiar_demarcacion extends SERVLET_ASISTENTE {
    private static final long serialVersionUID = 1L;

    @Override
    protected void execute(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException, LoginException, FailingHttpStatusCodeException {
        String mensaje = "";
        if (login(request)) {
            Usuario usuario = getUsuario(request);
            Integer tid = usuario.getDef_tid();
            String code = request.getParameter("demarcacion");
            boolean authorizedTeam = tid != null
                    && (tid.equals(usuario.getTid()) || tid.equals(usuario.getTid_nt()));
            if (!authorizedTeam && tid != null) {
                // CambiarEquipo también permite trabajar con selecciones que el usuario asesora.
                // Validar esa misma relación aquí, sin aceptar un tid arbitrario enviado por el cliente.
                UsuarioBO.cargar_scouts(usuario);
                if (usuario.getScout_de() != null) {
                    for (Usuario scoutOwner : usuario.getScout_de().values()) {
                        if (scoutOwner != null && tid.equals(scoutOwner.getTid_nt())) {
                            authorizedTeam = true;
                            break;
                        }
                    }
                }
            }
            if (!authorizedTeam) {
                throw new ServletException("The selected team does not belong to this account");
            }

            GrupoJugador group;
            String requestedGroupId = request.getParameter("groupId");
            try {
                if (requestedGroupId != null && !requestedGroupId.trim().isEmpty()) {
                    int groupId;
                    try {
                        groupId = Integer.parseInt(requestedGroupId.trim());
                    } catch (NumberFormatException e) {
                        throw new ServletException("Invalid player group", e);
                    }
                    group = GrupoJugadorDAO.obtenerGrupo(usuario.getLogin(), tid.intValue(), groupId);
                } else {
                    group = GrupoJugadorDAO.obtenerGrupoPredeterminado(code);
                }
            } catch (SQLException e) {
                throw new ServletException("Cannot load player group", e);
            }
            if (group == null) throw new ServletException("Unknown or unauthorized player group");

            Set<Integer> selected = new LinkedHashSet<Integer>();
            String rawPids = request.getParameter("pids");
            if (rawPids != null) {
                for (String value : rawPids.split(",")) {
                    if (value == null || value.trim().isEmpty()) continue;
                    try {
                        int pid = Integer.parseInt(value.trim());
                        if (pid <= 0) throw new NumberFormatException();
                        selected.add(Integer.valueOf(pid));
                    } catch (NumberFormatException e) {
                        throw new ServletException("Invalid player id", e);
                    }
                }
            }
            if (selected.isEmpty()) throw new ServletException("No players selected");

            List<Integer> pids = new ArrayList<Integer>(selected);
            try {
                GrupoJugadorDAO.asignarGrupo(usuario.getLogin(), tid.intValue(), pids, group.getId());
            } catch (SQLException e) {
                throw new ServletException("Cannot change player group", e);
            }

            mensaje = "Player group updated";
        }

        FlashMessage.success(request, "/asistente", mensaje);
        response.sendRedirect(request.getContextPath() + "/asistente");
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        doPost(request, response);
    }
}

package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.sql.SQLException;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.Usuario;

/** Creates, edits sumskills for, renames and deletes team-owned Assistant player groups. */
@WebServlet("/asistente/gestionar_grupo_jugadores")
public class Gestionar_grupo_jugadores extends SERVLET_ASISTENTE {
    private static final long serialVersionUID = 1L;

    @Override
    protected void execute(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String mensaje = "";
        if (login(request)) {
            Usuario usuario = (Usuario) request.getSession().getAttribute("usuario");
            String operacion = request.getParameter("operacion");
            try {
                if ("crear".equals(operacion)) {
                    GrupoJugadorDAO.crearGrupo(requireTeamId(usuario), request.getParameter("nombre"));
                } else if ("renombrar".equals(operacion)) {
                    GrupoJugadorDAO.renombrarGrupo(requireTeamId(usuario),
                            parseGroupId(request.getParameter("groupId")),
                            request.getParameter("nombre"));
                } else if ("eliminar".equals(operacion)) {
                    GrupoJugadorDAO.eliminarGrupo(requireTeamId(usuario),
                            parseGroupId(request.getParameter("groupId")));
                } else if ("sumskills".equals(operacion)) {
                    GrupoJugadorDAO.actualizarSumskills(requireTeamId(usuario),
                            parseGroupId(request.getParameter("groupId")),
                            parseWeight(request, "sumskill_rapidez"),
                            parseWeight(request, "sumskill_tecnica"),
                            parseWeight(request, "sumskill_pases"),
                            parseWeight(request, "sumskill_porteria"),
                            parseWeight(request, "sumskill_defensa"),
                            parseWeight(request, "sumskill_creacion"),
                            parseWeight(request, "sumskill_anotacion"));
                } else {
                    throw new ServletException("Unknown player group operation");
                }
                mensaje = "changed";
            } catch (SQLException e) {
                throw new ServletException("Cannot update player groups", e);
            } catch (IllegalArgumentException e) {
                throw new ServletException("Invalid player group operation", e);
            }
        }
        response.sendRedirect(request.getContextPath() + "/asistente?mensaje=" + mensaje);
    }

    private static int requireTeamId(Usuario usuario) throws ServletException {
        Integer tid = usuario == null ? null : usuario.getDef_tid();
        if (tid == null || tid.intValue() <= 0) throw new ServletException("A valid team is required");
        return tid.intValue();
    }

    private static int parseWeight(HttpServletRequest request, String name) throws ServletException {
        try {
            int value = Integer.parseInt(request.getParameter(name));
            if (value < 0 || value > 1000) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException e) {
            throw new ServletException("Invalid sumskill weight: " + name, e);
        }
    }

    private static int parseGroupId(String value) throws ServletException {
        try {
            int id = Integer.parseInt(value);
            if (id <= 0) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException e) {
            throw new ServletException("Invalid player group id", e);
        }
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        doPost(request, response);
    }
}

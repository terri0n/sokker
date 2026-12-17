package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.entity.Usuario;

/**
 * Cambia el color de varios jugadores sin consultar Sokker: es metadato local.
 */
@WebServlet("/asistente/cambiar_color")
public class Cambiar_color extends SERVLET_ASISTENTE {
    private static final long serialVersionUID = 1L;

    @Override
    protected void execute(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String mensaje = "";
        Usuario usuario = getUsuario(request);
        if (usuario != null) {
            Integer tid = usuario.getDef_tid();
            String rawPids = request.getParameter("pids");
            String color = request.getParameter("color");
            boolean historico = Util.getInt(request.getSession(), "historico") > 0;

            if (tid == null) throw new ServletException("No team selected");
            if (color == null || !color.matches("#[0-9a-fA-F]{6}"))
                throw new ServletException("Invalid player color");

            Set<Integer> selected = new LinkedHashSet<Integer>();
            if (rawPids != null) {
                for (String value : rawPids.split(",")) {
                    if (value == null || value.trim().isEmpty()) continue;
                    try {
                        int pid = Integer.parseInt(value.trim());
                        if (pid < 0) throw new NumberFormatException();
                        selected.add(Integer.valueOf(pid));
                    } catch (NumberFormatException e) {
                        throw new ServletException("Invalid player id", e);
                    }
                }
            }
            if (selected.isEmpty()) throw new ServletException("No players selected");

            _log(request, selected + " color=" + color);
            AsistenteBO.cambiar_color_jugadores(tid.intValue(),
                    new ArrayList<Integer>(selected), color, historico);
            mensaje = "changed";
        }

        response.sendRedirect(request.getContextPath() + "/asistente?mensaje=" + mensaje);
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        doPost(request, response);
    }
}

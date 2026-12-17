package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.text.ParseException;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.FlashMessage;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;

/**
 * Borra varios jugadores de golpe
 */
@WebServlet("/asistente/borrar_jugadores")
public class Borrar_jugadores extends SERVLET_ASISTENTE {
	private static final long serialVersionUID = 1L;
       	
    /**
     * @see HttpServlet#HttpServlet()
     */
    public Borrar_jugadores() {
        super();
    }

	/**
	 * @throws ParseException 
	 * @throws FailingHttpStatusCodeException 
	 * @see HttpServlet#doGet(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void execute(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException, LoginException, ParseException {
		String mensaje = "";
		
		if (login(request)) {
			Usuario usuario = (Usuario)request.getSession().getAttribute("usuario");
			Integer tid = usuario.getDef_tid();
			// La coma del final nos llega en el QueryString
			String pids = "," + Util.getString(request, "pids");
			boolean historico = Util.getInt(request.getSession(), "historico") > 0;

_log(request, pids);
			
			List<Jugador> jugadores = historico ? null : AsistenteBO.leer_jugadores(tid, usuario.getDef_equipo(), false, usuario);
			List<Jugador> jugadores_historico = AsistenteBO.leer_jugadores(tid, usuario.getDef_equipo(), true, usuario);

			if (historico) {
				Iterator<Jugador> it = jugadores_historico.iterator();
				while (it.hasNext()) {
					Jugador j = it.next();
					if (pids.indexOf("," + j.getPid() + ",") > -1) {
						// Borramos al jugador del histórico
						it.remove();
					}
				}
			} else {
				Iterator<Jugador> it = jugadores.iterator();
				while (it.hasNext()) {
					Jugador j = it.next();
					if (pids.indexOf("," + j.getPid() + ",") > -1) {
						// Movemos al jugador al histórico
						if (j.getPid() > 0) {
							// Solo si no es el de prueba
							jugadores_historico.add(j);
						}
						it.remove();
					}
				}
			}
			
			// La edición de una plantilla local no requiere consultar Sokker:
			// la jornada no se utiliza en grabar_jugadores y la operación debe
			// funcionar también para datasets compartidos de selecciones.
			int jornadaActual = usuario.getDef_jornada() == null ? 0 : usuario.getDef_jornada().intValue();
			if (!historico) {
				AsistenteBO.grabar_jugadores(jugadores, tid, jornadaActual, false);
			}
			AsistenteBO.grabar_jugadores(jugadores_historico, tid, jornadaActual, true);

			mensaje = "removed";
		}

		FlashMessage.success(request, "/asistente", mensaje);
		response.sendRedirect(request.getContextPath() + "/asistente");
	}

	/**
	 * @see HttpServlet#doPost(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doPost(request, response);
	}
}

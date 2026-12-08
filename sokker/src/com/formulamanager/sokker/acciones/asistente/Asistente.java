package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.NtdbBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.GrupoJugador;
import com.formulamanager.sokker.entity.Usuario;

/**
 * Servlet implementation class Main
 */
@WebServlet("/asistente")
public class Asistente extends SERVLET_ASISTENTE {
	private static final long serialVersionUID = 1L;
       
    /**
     * @see HttpServlet#HttpServlet()
     */
    public Asistente() {
        super();
    }

	/**
	 * @see HttpServlet#doGet(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void execute(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		if (!login(request)) {
			request.getRequestDispatcher("/jsp/asistente/login.jsp").forward(request, response);
		} else {
			boolean juveniles = Util.getInt(request.getSession(), "juveniles") > 0;
			boolean historico = Util.getInt(request.getSession(), "historico") > 0;
			
			// Leer jugadores
			Usuario usuario = getUsuario(request);
			// La relación de scouts se carga bajo demanda, pero el menú principal la necesita
			// para mostrar los enlaces de cambio a las selecciones que el usuario asesora.
			if (usuario.getDef_tid() > NtdbBO.MAX_ID_SELECCION) {
				UsuarioBO.cargar_scouts(usuario);
			}
			Integer tid = usuario.getDef_tid();
			AsistenteBO.setActualizado(request, usuario, null);
			if (!juveniles) {
				try {
					request.setAttribute("grupos_jugadores", GrupoJugadorDAO.obtenerGrupos(usuario.getLogin()));
					request.setAttribute("asignaciones_grupos_jugadores", GrupoJugadorDAO.obtenerAsignaciones(usuario.getLogin(), tid.intValue()));
				} catch (java.sql.SQLException e) {
					throw new ServletException("No se pudieron cargar las etiquetas de jugadores", e);
				}
			}

			if (juveniles) {
				List<Juvenil> lista_juveniles = AsistenteBO.leer_juveniles(tid, historico, usuario);
				if (historico) {
					Collections.sort(lista_juveniles, Jugador.getComparator_nombre());
				} else {
					Collections.sort(lista_juveniles);
				}
				AsistenteBO.calcular_juveniles(lista_juveniles);

//for (Juvenil j : lista_juveniles) {
//	Juvenil ultimo = j;
//	while (ultimo.getOriginal() != null) {
//		ultimo = ultimo.getOriginal();
//	}
//	System.out.println(j.getNombre() + " " + ultimo.getJornada() + " " + ultimo.getEdad());
//}
				request.setAttribute("jugadores", lista_juveniles);
			} else {
				List<Jugador> lista_jugadores = AsistenteBO.leer_jugadores_resumen(tid, usuario.getDef_equipo(), historico, usuario);
                Collections.sort(lista_jugadores, Jugador.getComparator());
                // El histórico de entrenamiento se calcula solo al desplegar el jugador
                // o solicitar su proyección.

				if (tid > NtdbBO.MAX_ID_SELECCION) {
					// Solo reconstruimos el historial de juveniles que corresponde a jugadores actuales.
					Set<String> nombres_jugadores = new HashSet<>();
					for (Jugador jugador : lista_jugadores) {
						nombres_jugadores.add(jugador.getNombre());
					}
					List<Juvenil> lista_juveniles_historico = AsistenteBO.leer_juveniles(tid, true, usuario, nombres_jugadores);
				
					// Asociamos los juveniles a los jugadores
					HashMap<String, Juvenil> hm_juveniles = new HashMap<>();
					for (Juvenil juv : lista_juveniles_historico) {
						hm_juveniles.put(juv.getNombre(), juv);
					}
					for (Jugador jug : lista_jugadores) {
						Juvenil juv = hm_juveniles.get(jug.getNombre());
						if (juv != null) {
							juv.calcular_niveles();
							jug.setJuvenil(juv);
						}
					}
				}
				
				request.setAttribute("jugadores", lista_jugadores);
				request.setAttribute("salario_jugadores", getSalario(lista_jugadores));
			}
			
			request.getRequestDispatcher("/jsp/asistente/asistente.jsp").forward(request, response);
		}
	}

	private static BigDecimal getSalario(List<Jugador> jugadores) {
		BigDecimal salario = BigDecimal.ZERO;
		for (Jugador jugador : jugadores) {
			salario = salario.add(jugador.getSalario_pais());
		}
		return salario;
	}
	
	@Override
	protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		//doGet(req, resp);
	}

	@Override
	protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
		execute(req, resp);
	}
}

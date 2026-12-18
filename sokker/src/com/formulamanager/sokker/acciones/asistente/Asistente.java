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
import com.formulamanager.sokker.auxiliares.FlashMessage;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.NtdbBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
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
		FlashMessage.consume(request, "/asistente");
		if (!login(request)) {
			request.getRequestDispatcher("/jsp/asistente/login.jsp").forward(request, response);
		} else {
			boolean juveniles = Util.getInt(request.getSession(), "juveniles") > 0;
			boolean historico = Util.getInt(request.getSession(), "historico") > 0;
			
			// Leer jugadores
			long perfRequestStart = System.nanoTime();
			long perfStageStart = perfRequestStart;
			Usuario usuario = getUsuario(request);
			System.out.printf("[PERF][asistente] getUsuario: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
			perfStageStart = System.nanoTime();
			// La relación de scouts se carga bajo demanda, pero el menú principal la necesita
			// para mostrar los enlaces de cambio a las selecciones que el usuario asesora.
			if (usuario.getDef_tid() > NtdbBO.MAX_ID_SELECCION) {
				UsuarioBO.recargar_scouts(usuario);
			}
			System.out.printf("[PERF][asistente] cargar_scouts: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
			Integer tid = usuario.getDef_tid();
			perfStageStart = System.nanoTime();
			AsistenteBO.setActualizado(request, usuario, null);
			System.out.printf("[PERF][asistente] setActualizado: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
			if (!juveniles) {
				try {
					perfStageStart = System.nanoTime();
					request.setAttribute("grupos_jugadores", GrupoJugadorDAO.obtenerGrupos(usuario.getLogin()));
					System.out.printf("[PERF][asistente] obtenerGrupos: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
					perfStageStart = System.nanoTime();
					request.setAttribute("asignaciones_grupos_jugadores", GrupoJugadorDAO.obtenerAsignaciones(usuario.getLogin(), tid.intValue(), historico));
					System.out.printf("[PERF][asistente] obtenerAsignaciones: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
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
				perfStageStart = System.nanoTime();
				List<Jugador> lista_jugadores = AsistenteBO.leer_jugadores_resumen(tid, usuario.getDef_equipo(), historico, usuario);
				System.out.printf("[PERF][asistente] leer_jugadores_resumen (%d jugadores): %.1f ms%n", lista_jugadores.size(), (System.nanoTime() - perfStageStart) / 1_000_000.0);
				perfStageStart = System.nanoTime();
                Collections.sort(lista_jugadores, Jugador.getComparator());
				System.out.printf("[PERF][asistente] ordenar jugadores: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
                // El histórico completo se calcula solo al desplegar el jugador o solicitar su proyección.
                // La tabla principal carga aparte la ventana mínima para los indicadores de POP cercano.


				request.setAttribute("jugadores", lista_jugadores);
				perfStageStart = System.nanoTime();
				request.setAttribute("salario_jugadores", getSalario(lista_jugadores));
				System.out.printf("[PERF][asistente] calcular salario: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
			}
			
			System.out.printf("[PERF][asistente] preparación previa al JSP: %.1f ms%n", (System.nanoTime() - perfRequestStart) / 1_000_000.0);
			perfStageStart = System.nanoTime();
			request.getRequestDispatcher("/jsp/asistente/asistente.jsp").forward(request, response);
			System.out.printf("[PERF][asistente] forward JSP completo: %.1f ms%n", (System.nanoTime() - perfStageStart) / 1_000_000.0);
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

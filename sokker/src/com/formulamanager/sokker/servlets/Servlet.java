package com.formulamanager.sokker.servlets;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLDecoder;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Scanner;
import java.sql.SQLException;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.SystemUtil;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.EquipoBO;
import com.formulamanager.sokker.bo.NtdbBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.GrupoJugador;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.Usuario;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;

@WebServlet("/servlet/*")
public class Servlet extends SERVLET_ASISTENTE {
	private static final long serialVersionUID = 1L;

	@Override
	protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		response.setContentType("text/plain;charset=UTF-8");
		String accion = request.getPathInfo();

		Usuario usuario = getUsuario(request);
		if (usuario != null || accion.equals("/ip")) {
			try {
				String salida = (String) getClass().getDeclaredMethod(accion.split("/")[1], HttpServletRequest.class, HttpServletResponse.class, Usuario.class).invoke(this, request, response, usuario);
				if (salida != null) {
					response.getWriter().write(salida);
				}
			} catch (IllegalAccessException | IllegalArgumentException | InvocationTargetException | NoSuchMethodException | SecurityException e) {
				Throwable cause = e instanceof InvocationTargetException && ((InvocationTargetException)e).getCause() != null
						? ((InvocationTargetException)e).getCause() : e;
				cause.printStackTrace();
				if (!response.isCommitted()) {
					response.resetBuffer();
					response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
					response.setContentType("text/plain;charset=UTF-8");
					String message = cause.getMessage();
					response.getWriter().write(message == null || message.trim().isEmpty()
							? "Error interno al procesar la petición (" + cause.getClass().getSimpleName() + ")."
							: message);
				}
			}
		} else {
			response.sendError(401, "Session expired");
//			response.getWriter().write("Session expired");
		}
	}
	
	/**
	 * Genera bajo demanda el formulario de edición de un jugador.
	 * El PID se resuelve dentro del equipo y del ámbito (actual/histórico) de la sesión.
	 */
	public String editar_jugador(HttpServletRequest request, HttpServletResponse response, Usuario usuario) {
		response.setContentType("text/html;charset=UTF-8");
		response.setHeader("Cache-Control", "no-store");
		if (usuario == null) {
			try { response.sendError(HttpServletResponse.SC_UNAUTHORIZED); } catch (IOException ignored) {}
			return null;
		}
		final int pid;
		try {
			pid = Integer.parseInt(request.getParameter("pid"));
		} catch (Exception e) {
			try { response.sendError(HttpServletResponse.SC_BAD_REQUEST); } catch (IOException ignored) {}
			return null;
		}
		boolean historico = Util.getInt(request.getSession(), "historico") > 0;
		try {
			Jugador jugador = AsistenteBO.leer_jugador_resumen(usuario.getDef_tid(), usuario.getDef_equipo(), historico, usuario, pid);
			if (jugador == null) {
				response.sendError(HttpServletResponse.SC_NOT_FOUND);
				return null;
			}
			request.setAttribute("j", jugador);
			request.setAttribute("grupos_jugadores", GrupoJugadorDAO.obtenerGrupos(usuario.getDef_tid()));
			request.setAttribute("asignaciones_grupos_jugadores",
					GrupoJugadorDAO.obtenerAsignaciones(usuario.getDef_tid(), historico));
			request.getRequestDispatcher("/WEB-INF/jsp/asistente/editar_jugador.jsp").include(request, response);
		} catch (IOException | ServletException | SQLException | RuntimeException e) {
			e.printStackTrace();
			try {
				if (!response.isCommitted()) response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
			} catch (IOException ignored) {}
		}
		return null;
	}

	public String jugador_bbcode(HttpServletRequest request, HttpServletResponse response, Usuario usuario) {
		int pid = Integer.valueOf(request.getParameter("pid"));
		Jugador j = AsistenteBO.buscar_jugador(request, pid, false, false);
		
		return j == null ? "Not found" : j.getStr_bbcode();
	}

	public String exportar_bbcode(HttpServletRequest request, HttpServletResponse response, Usuario usuario) {
		// La coma del final nos llega en el QueryString
		String pids = "," + request.getQueryString();
		boolean historico = Util.getInt(request.getSession(), "historico") > 0;
		List<Jugador> jugadores = leer_lista_jugadores(pids, usuario, historico);
		
		return AsistenteBO.exportar_jugadores(jugadores);
	}
	
	private List<Jugador> leer_lista_jugadores(String pids, Usuario usuario, boolean historico) {
		List<Jugador> jugadores = new ArrayList<Jugador>();
		
		List<Jugador> lista_jugadores = AsistenteBO.leer_jugadores(usuario.getDef_tid(), usuario.getDef_equipo(), historico, usuario);
		for (Jugador j : lista_jugadores) {
			// Si no se envía ningún PID se devuelven todos los jugadores
			// NOTA: -3 porque pids tiene la coma del inicio y de la queryString tendría que venir con una coma al final
			if (pids.indexOf("," + j.getPid() + ",") > -1 || pids.length() < 3) {
				jugadores.add(j);
			}
		}
		return jugadores;
	}

	/**
	 * Exporta una lista de jugadores a una URL externa
	 * 
	 * @param request
	 * @param response
	 * @param usuario
	 * @return "ok" si todo ha ido bien
	 * @throws FailingHttpStatusCodeException
	 * @throws MalformedURLException
	 * @throws LoginException
	 * @throws IOException
	 * @throws ParseException
	 */
	public String exportar_url(HttpServletRequest request, HttpServletResponse response, Usuario usuario) throws FailingHttpStatusCodeException, MalformedURLException, LoginException, IOException, ParseException {
		URL url = new URL(request.getParameter("url"));
		String pids = "," + request.getParameter("pids");
		boolean historico = Util.getInt(request.getSession(), "historico") > 0;
		List<Jugador> jugadores = leer_lista_jugadores(pids, usuario, historico);

		new Navegador() {
			@Override
			protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
				for (Jugador j : jugadores) {
					NtdbBO.actualizar_jugador_remoto(navegador, j, url, usuario);
				}
			}
		};
		
		return jugadores.size() + "";
	}
	
	/**
	 * Devuelve bajo demanda el historial de entrenamiento de un único jugador.
	 * El jugador se resuelve en el equipo de la sesión y, si existe consentimiento
	 * bilateral, se enlazan en memoria las jornadas del club vendedor usando su
	 * propia configuración. Esos registros no se guardan en el equipo destino.
	 */
    /**
     * Legacy endpoint for clients that still request training-derived projection inputs.
     * The current projection dialog is initialized from the player row and does not call it.
     */
    public String proyeccion_jugador(HttpServletRequest request, HttpServletResponse response, Usuario usuario) {
        response.setContentType("application/json;charset=UTF-8");
        final int pid;
        try {
            pid = Integer.parseInt(request.getParameter("pid"));
        } catch (Exception e) {
            try { response.sendError(HttpServletResponse.SC_BAD_REQUEST); } catch (IOException ignorado) {}
            return null;
        }
        if (usuario == null) {
            try { response.sendError(HttpServletResponse.SC_UNAUTHORIZED); } catch (IOException ignorado) {}
            return null;
        }

        boolean historico = Util.getInt(request.getSession(), "historico") > 0;
        try {
            Jugador jugador = AsistenteBO.leer_jugador(usuario.getDef_tid(), usuario.getDef_equipo(), historico, usuario, pid);
            if (jugador == null) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return null;
            }
            jugador.calcular_entrenamiento2();
            jugador.calcular_talento2();

            String[] extra = jugador.getEntrenamientoExtra().split(",");
            if (extra.length != 8) throw new IllegalStateException("Invalid training projection data for player " + pid);
            StringBuilder json = new StringBuilder("{" + '"' + "extra" + '"' + ":[");
            for (int i = 0; i < extra.length; i++) {
                if (i > 0) json.append(',');
                json.append(Float.toString(Float.parseFloat(extra[i])));
            }
            json.append("]," + '"' + "talento" + '"' + ":").append(Double.toString(jugador.getTalento_medio())).append('}');
            response.getWriter().write(json.toString());
        } catch (IOException | RuntimeException e) {
            e.printStackTrace();
            try {
                if (!response.isCommitted()) response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            } catch (IOException ignorado) {}
        }
        return null;
    }

	public String entrenamiento(HttpServletRequest request, HttpServletResponse response, Usuario usuario) {
		response.setContentType("text/html;charset=UTF-8");
		int pid;
		try {
			pid = Integer.parseInt(request.getParameter("pid"));
		} catch (Exception e) {
			try { response.sendError(HttpServletResponse.SC_BAD_REQUEST); } catch (IOException ignorado) {}
			return null;
		}

		if (usuario.getDef_tid() <= NtdbBO.MAX_ID_SELECCION) {
			try { response.sendError(HttpServletResponse.SC_FORBIDDEN); } catch (IOException ignorado) {}
			return null;
		}

		boolean historico = Util.getInt(request.getSession(), "historico") > 0;
		try {
			Jugador jugador = AsistenteBO.leer_jugador(usuario.getDef_tid(), usuario.getDef_equipo(), historico, usuario, pid);
			if (jugador == null) {
				response.sendError(HttpServletResponse.SC_NOT_FOUND);
				return null;
			}
			jugador.calcular_entrenamiento2();
			jugador.calcular_talento2();
			request.setAttribute("j", jugador);
			request.getRequestDispatcher("/WEB-INF/jsp/asistente/entrenamiento.jsp").include(request, response);
		} catch (ServletException | IOException | RuntimeException e) {
			e.printStackTrace();
			try {
				if (!response.isCommitted()) {
					response.resetBuffer();
					response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
					response.setContentType("text/plain;charset=UTF-8");
					String message = e.getMessage();
					response.getWriter().write(message == null || message.trim().isEmpty()
							? "Error interno al cargar el entrenamiento (" + e.getClass().getSimpleName() + ")."
							: message);
				}
			} catch (IOException ignorado) {}
		}
		return null;
	}

	public String datos_grafica(HttpServletRequest request, HttpServletResponse response, Usuario usuario) {
		response.setContentType("application/json;charset=UTF-8");

		int pid = Integer.valueOf(request.getParameter("pid"));
		String tipo = request.getParameter("tipo");
		boolean historico = Util.getInt(request.getSession(), "historico") > 0
				|| "1".equals(request.getParameter("historico"));
		boolean juveniles = "talento".equals(tipo);
		Jugador j = AsistenteBO.buscar_jugador(request, pid, historico, juveniles);

		if (j != null) {
			switch (tipo) {
				// Jugadores
				case "valor":				return j.getDatos_grafica_valor();
				case "forma":				return j.getDatos_grafica_forma();
				case "condicion":			return j.getDatos_grafica_condicion();
				case "rapidez":				return j.getDatos_grafica_rapidez();
				case "tecnica":				return j.getDatos_grafica_tecnica();
				case "pases":				return j.getDatos_grafica_pases();
				case "porteria":			return j.getDatos_grafica_porteria();
				case "defensa":				return j.getDatos_grafica_defensa();
				case "creacion":			return j.getDatos_grafica_creacion();
				case "anotacion":			return j.getDatos_grafica_anotacion();
				case "experiencia":			return j.getDatos_grafica_experiencia();
				case "disciplina_tactica":	return j.getDatos_grafica_disciplina_tactica();
				case "trabajo_en_equipo":	return j.getDatos_grafica_trabajo_en_equipo();
				case "suma_habilidades": {
					try {
						// Historical player records contain historical demarcations. The active
						// display group is stored separately and must always come from PLAYER,
						// never from PLAYER_HISTORY.
						Jugador jugadorActual = historico
								? AsistenteBO.leer_jugador_resumen(usuario.getDef_tid(), usuario.getDef_equipo(),
										false, usuario, Integer.valueOf(pid))
								: j;
						// The active PLAYER row is authoritative even when the graph is
						// displaying PLAYER_HISTORY. If the player has no active row,
						// use the assignment carried by its latest historical record.
						GrupoJugador grupoActual = GrupoJugadorDAO.obtenerAsignaciones(
								usuario.getDef_tid().intValue(), false).get(Integer.valueOf(pid));
						if (grupoActual == null && historico) {
							grupoActual = GrupoJugadorDAO.obtenerAsignaciones(
									usuario.getDef_tid().intValue(), true).get(Integer.valueOf(pid));
						}

						Jugador.DEMARCACION_ASISTENTE demarcacionActual = null;
						if (grupoActual != null && grupoActual.getCode() != null) {
							try {
								demarcacionActual = Jugador.DEMARCACION_ASISTENTE.valueOf(grupoActual.getCode());
							} catch (IllegalArgumentException ignored) {
								// Unknown future display-group codes do not change skill weighting.
							}
						}
						// Custom groups have no position code; use the player's current
						// assistant demarcation as the weighting fallback.
						if (demarcacionActual == null && jugadorActual != null) {
							demarcacionActual = jugadorActual.getDemarcacion();
						}
						if (demarcacionActual == null) demarcacionActual = j.getDemarcacion();

						System.out.println("[sumskills] REQUEST pid=" + pid
								+ " historico=" + historico
								+ " snapshotDemarcacion=" + j.getDemarcacion()
								+ " currentFound=" + (jugadorActual != null)
								+ " currentDemarcacion=" + (jugadorActual == null ? null : jugadorActual.getDemarcacion())
								+ " currentGroupId=" + (jugadorActual == null ? null : jugadorActual.getGrupoId())
								+ " currentGroup=" + (grupoActual == null ? null : grupoActual.getName())
								+ " currentGroupCode=" + (grupoActual == null ? null : grupoActual.getCode())
								+ " effectiveDemarcacion=" + demarcacionActual
								+ " rootRound=" + j.getJornada()
								+ " rounds=" + j.getNum_jornadas());
						return j.getDatos_grafica_suma_habilidades(demarcacionActual);
					} catch (IOException | SQLException e) {
						throw new IllegalStateException("Cannot resolve current player group for sumskill graph", e);
					}
				}
				// Juveniles
				case "talento":				
					((Juvenil)j).calcular_niveles();
					return ((Juvenil)j).getDatos_grafica_nivel();
			}
		}
		
		return "Not found";
	}

	/**
	 * Recibo la ip nada m�s cargarse la p�gina y la guardo en la sesi�n
	 * Solo conf�o en el env�o si la diferencia de timestamp es menor que 5000
	 */
	public void ip(HttpServletRequest request, HttpServletResponse response, Usuario nul) {
		Object timestampValue = request.getSession().getAttribute("timestamp");
		if (!(timestampValue instanceof Long)) return;

		long elapsed = new Date().getTime() - ((Long) timestampValue).longValue();
		if (elapsed < 0 || elapsed >= 5000) return;

		String ip = request.getParameter("ip");
		if (ip != null) {
			ip = ip.trim();
			if (ip.length() > 0 && !"unknown".equalsIgnoreCase(ip) && ip.indexOf(',') < 0) {
				request.getSession().setAttribute("ip", ip);
			}
		}
	}

	public void guardar_notas(HttpServletRequest request, HttpServletResponse response, Usuario usuario) throws IOException {
		String notas = URLDecoder.decode(request.getQueryString(), "UTF-8");
		if (notas.length() > 5000) {
			notas = notas.substring(0, 5000);
		}
		usuario.setNotas(notas);
		UsuarioBO.grabar_usuario(usuario);
	}

	public void descargar(HttpServletRequest request, HttpServletResponse response, Usuario usuario) throws IOException {
		String archivo;
		switch (Util.getInteger(request, "tipo")) {
			case 1: archivo = "_" + usuario.getLogin().toLowerCase() + ".properties";
					break;
			case 2: archivo = usuario.getDef_tid() + ".properties";
					break;
			case 3: archivo = usuario.getDef_tid() + "_juveniles.properties";
					break;
			case 4: archivo = usuario.getDef_tid() + "_historico.properties";
					break;
			case 5: archivo = usuario.getDef_tid() + "_juveniles_historico.properties";
					break;
			default: throw new RuntimeException("tipo incorrecto");
		}
		
		response.setContentType("text/plain;charset=UTF-8");
		response.setHeader("Content-Disposition","attachment; filename=\"" + archivo + "\"");

		File myObj = new File(SystemUtil.getVar("path") + archivo);
		Scanner myReader = new Scanner(myObj);
		while (myReader.hasNextLine()) {
			String data = myReader.nextLine();
			response.getWriter().println(data);
		}
		myReader.close();
	}
	
	public String enviar_skmail(HttpServletRequest request, HttpServletResponse response, Usuario usuario) throws IOException, FailingHttpStatusCodeException, LoginException, ParseException {
		if (request.getParameter("confirmed2").equals("1")) {
			String[] pids = request.getParameter("pids").split(",");
			String asunto = request.getParameter("asunto");
			String mensaje = request.getParameter("mensaje");
			String ilogin = request.getParameter("ilogin");
			String ipassword = request.getParameter("ipassword");

			// Usamos un navegador sin xml para enviar los sk-mails y otro xml para obtener el login del due�o del jugador
			new Navegador(true, request) {
				@Override
				protected void execute(WebClient navegador_xml) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
					new Navegador(false, ilogin, ipassword, request) {
						@Override
						protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
							boolean primero = true;
							for (String pid : pids) {
								Jugador j = AsistenteBO.buscar_jugador(request, Integer.valueOf(pid), false, false);
								if (j != null) {
									if (primero) {
										primero = false;
									} else {
										try {
											Thread.sleep(200);
										} catch (InterruptedException e) {
											e.printStackTrace();
										}
									}
									j.setLogin_duenyo(EquipoBO.obtener_login(j.getTid(), navegador_xml));
									//j.setLogin_duenyo("terrion");
									if (j.getLogin_duenyo() != null) {
										AsistenteBO.mandar_skmail(navegador, asunto, mensaje, j);
									}
								}
							}
						}
					};
				}
			};
			
			return "ok";
		} else {
			throw new RuntimeException("Login not confirmed");
		}
	}

	@Override
	protected void execute(HttpServletRequest req, HttpServletResponse resp) throws LoginException, ServletException, IOException, FailingHttpStatusCodeException, ParseException {
		
	}
}

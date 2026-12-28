package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.net.MalformedURLException;
import java.text.ParseException;
import java.util.Date;
import java.util.List;
import java.util.Set;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.auxiliares.FlashMessage;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.bo.NtdbBO;
import com.formulamanager.sokker.dao.AsistenteDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Jugador.DEMARCACION_ASISTENTE;
import com.formulamanager.sokker.entity.Usuario;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;

/**
 * Actualiza las habilidades originales de un jugador
 * 
 * NOTA: si el jugador es de prueba el PID llegará vacío
 */
@WebServlet("/asistente/grabar")
public class Grabar extends SERVLET_ASISTENTE {
	private static final long serialVersionUID = 1L;
       	
    /**
     * @see HttpServlet#HttpServlet()
     */
    public Grabar() {
        super();
    }

	/**
	 * @throws ParseException 
	 * @throws FailingHttpStatusCodeException 
	 * @see HttpServlet#doGet(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void execute(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException, LoginException, FailingHttpStatusCodeException, ParseException {
		String mensaje[] = {""};
		final boolean[] jugadorGuardado = { false };
		
		if (login(request)) {
			final Usuario _usuario = getUsuario(request);
			final Integer tid = _usuario.getDef_tid();

			final Integer pid = Util.getInteger(request, "pid");
			final Integer condicion = Util.getInteger(request, "stamina");
			final Integer rapidez = Util.getInteger(request, "pace");
			final Integer tecnica = Util.getInteger(request, "technique");
			final Integer pases = Util.getInteger(request, "passing");
			final Integer porteria = Util.getInteger(request, "keeper");
			final Integer defensa = Util.getInteger(request, "defender");
			final Integer creacion = Util.getInteger(request, "playmaker");
			final Integer anotacion = Util.getInteger(request, "striker");
			final String demarcacionParam = Util.getString(request, "demarcacion");
			// The current player editor manages positions through player groups.
			// Keep accepting the legacy parameter when an older form still sends it.
			final DEMARCACION_ASISTENTE demarcacion = demarcacionParam == null || demarcacionParam.trim().isEmpty()
					? null : DEMARCACION_ASISTENTE.valueOf(demarcacionParam.trim());
			final String groupIdParam = Util.getString(request, "groupId");
			final Integer groupId;
			if (groupIdParam == null || groupIdParam.trim().isEmpty()) {
				groupId = null;
			} else {
				try {
					groupId = Integer.valueOf(groupIdParam.trim());
					if (groupId.intValue() <= 0) throw new NumberFormatException();
				} catch (NumberFormatException e) {
					throw new ServletException("Invalid player group", e);
				}
			}
			final boolean fiable = Util.getBoolean(request, "fiable");
			final boolean destacar = Util.getBoolean(request, "destacar");
			final String[] notas = new String[] { Util.getString(request, "notas") };
			if (notas[0] != null && notas[0].length() > 5000) {
				notas[0] = notas[0].substring(0, 5000);
			}
			final String color = Util.getString(request, "color");
			final Integer edad = Util.getInteger(request, "edad");	// Para jugador de pruebas

			// Do not let an incomplete test-player submission reach persistence.
			// New test players have no PID; the existing test player is stored with PID 0.
			final boolean jugadorPrueba = pid == null || pid.intValue() <= 0;
			if ((pid == null && edad == null)
					|| (jugadorPrueba && (condicion == null || rapidez == null
						|| tecnica == null || pases == null || porteria == null
						|| defensa == null || creacion == null || anotacion == null))) {
				FlashMessage.error(request, "/asistente", "All player fields are required.");
				response.sendRedirect(request.getContextPath() + "/asistente");
				return;
			}

_log(request, pid + " " + condicion + " " + rapidez + " " + tecnica + " " + pases + " " + porteria + " " + defensa + " " + creacion + " " + anotacion + " " + demarcacion + " " + fiable + " " + destacar + " " + notas[0]);
			
			new Navegador(true, request) {
				@Override
				protected void execute(WebClient navegadorXML) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
					int jornada_actual = obtener_jornada(navegadorXML);
					final int ajuste_edad = getAjuste_edad();
					
					try {
						// Leo los valores públicos del jugador
						new Navegador(false, request) {
							@Override
							protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
								// Load only the edited player. A manual edit must not
								// rebuild and replace the complete team/NT dataset.
								Jugador j_anterior = pid == null ? null
										: AsistenteBO.leer_jugador_para_edicion(tid, _usuario.getDef_equipo(),
												_usuario, pid);
								Jugador j_nuevo;
								if (pid == null) {
									j_nuevo = new Jugador(0, Util.getTexto(request.getLocale().getLanguage(), "menu.test_player"), edad, 0, tid, _usuario);
									// Contexto auxiliar en memoria; el registro persistido es el Jugador PID 0.
									Usuario usuario2 = new Usuario("prueba/" + _usuario.getTid(), _usuario);
									j_nuevo.setUsuario2(usuario2);
									UsuarioBO.grabar_usuario(usuario2);
									j_nuevo.setJornada(jornada_actual);
									j_nuevo.setPais(_usuario.getCountryID());
									j_nuevo.setPeso(0);
									j_nuevo.setAltura(0);
									j_nuevo.setIMC(0);
									
								} else if (pid.intValue() <= 0) {
									// Test players are local records (PID 0), not Sokker API players.
									if (j_anterior == null) {
										throw new IOException("Test player not found");
									}
									j_nuevo = j_anterior;
								} else {
									// Conservamos el +1 histórico del jueves, pero nunca aplicamos el -1 al estado actual.
									j_nuevo = AsistenteDAO.obtener_jugador(pid, tid < NtdbBO.MAX_ID_SELECCION,
											jornada_actual, ajuste_edad > 0, _usuario, navegador,
											tid > NtdbBO.MAX_ID_SELECCION ? tid : null);
									if (j_nuevo == null) {
										throw new IOException("Sokker did not return player " + pid);
									}

									// Las selecciones no tienen entrenamiento de club ni endpoint
									// de entrenamiento avanzado. No consultar ese recurso desde NTDB.
									if (tid > NtdbBO.MAX_ID_SELECCION) {
										Set<Integer> avanzados = AsistenteDAO.obtener_entrenamiento_avanzado(navegador);
										j_nuevo.setEntrenamiento_avanzado(avanzados.contains(j_nuevo.getPid()));
									}
								}

                                // Update NT skills only when the submitted values actually differ.
                                if ((tid < NtdbBO.MAX_ID_SELECCION
                                        && Util.invl(j_nuevo.getEn_venta()) == 0
                                        && (Util.invl(condicion) != 0 || Util.invl(rapidez) != 0
                                            || Util.invl(tecnica) != 0 || Util.invl(pases) != 0
                                            || Util.invl(porteria) != 0 || Util.invl(defensa) != 0
                                            || Util.invl(creacion) != 0 || Util.invl(anotacion) != 0))
                                        || jugadorPrueba) {
                                    if (j_anterior == null
                                            || !java.util.Objects.equals(rapidez, j_anterior.getRapidez())
                                            || !java.util.Objects.equals(tecnica, j_anterior.getTecnica())
                                            || !java.util.Objects.equals(pases, j_anterior.getPases())
                                            || !java.util.Objects.equals(porteria, j_anterior.getPorteria())
                                            || !java.util.Objects.equals(defensa, j_anterior.getDefensa())
                                            || !java.util.Objects.equals(creacion, j_anterior.getCreacion())
                                            || !java.util.Objects.equals(condicion, j_anterior.getCondicion())
                                            || !java.util.Objects.equals(anotacion, j_anterior.getAnotacion())) {
                                        j_nuevo.setCondicion(condicion);
                                        j_nuevo.setRapidez(rapidez);
                                        j_nuevo.setTecnica(tecnica);
                                        j_nuevo.setPases(pases);
                                        j_nuevo.setPorteria(porteria);
                                        j_nuevo.setDefensa(defensa);
                                        j_nuevo.setCreacion(creacion);
                                        j_nuevo.setAnotacion(anotacion);
                                        j_nuevo.setActualizado(fiable);
                                        j_nuevo.setFecha(new Date());
                                    }
                                }

                                if (j_anterior != null) {
                                    // PID 0 is already the persisted local player; combining it
                                    // with itself would duplicate metadata such as notes.
                                    if (pid.intValue() > 0) {
                                        j_nuevo = AsistenteBO.combinar_jugadores(j_nuevo, j_anterior);
                                    }
                                    // Editing local metadata must not refresh the market value.
                                    j_nuevo.setValor(j_anterior.getValor());
                                }

                                // A manually selected Assistant group takes precedence over
                                // Sokker's training position. TeamPlayerDAO validates ownership
                                // inside the same transaction that persists the player.
                                if (groupId != null) {
                                    j_nuevo.setGrupoId(groupId);
                                } else if (j_anterior == null) {
                                    // Backward compatibility for older forms without groupId.
                                    com.formulamanager.sokker.entity.Jugador.DEMARCACION position =
                                            j_nuevo.getDemarcacion_entrenamiento();
                                    String initialGroup = demarcacion != null ? demarcacion.name()
                                            : position == null ? "OTRA" : position.name();
                                    AsistenteBO.asignarGrupoInicial(j_nuevo, initialGroup);
                                }

                                j_nuevo.setColor(color);
                                j_nuevo.setDestacar(destacar);
                                j_nuevo.setNotas(notas[0]);

                                AsistenteBO.grabar_jugador(j_nuevo, tid, jornada_actual, false);
                                jugadorGuardado[0] = true;

							}
						};

						mensaje[0] = "updated";
					} catch (Exception e) {
						e.printStackTrace();
						mensaje[0] = jugadorGuardado[0]
							? "Error updating player group: " + describeException(e)
							: "Error saving player: " + describeException(e);
					}
				}
			};
		}

		if (mensaje[0].startsWith("Error")) FlashMessage.error(request, "/asistente", mensaje[0]);
		else FlashMessage.success(request, "/asistente", mensaje[0]);
		response.sendRedirect(request.getContextPath() + "/asistente");
	}

	private static String describeException(Throwable error) {
		StringBuilder description = new StringBuilder();
		Throwable current = error;
		while (current != null) {
			if (description.length() > 0) description.append(" <- ");
			String message = current.getMessage();
			description.append(current.getClass().getSimpleName());
			if (message != null && !message.trim().isEmpty()) description.append(": ").append(message);
			current = current.getCause();
		}
		return description.toString();
	}

	/**
	 * @see HttpServlet#doPost(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
//		doPost(request, response);
	}
}

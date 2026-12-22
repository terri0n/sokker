package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.MalformedURLException;
import java.text.ParseException;
import java.util.LinkedHashMap;
import java.util.List;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.JSONUtil;
import com.formulamanager.sokker.auxiliares.FlashMessage;
import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.dao.AsistenteDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;
import com.jayway.jsonpath.JsonPath;

/**
 * Actualiza las habilidades originales de un jugador
 */
@WebServlet("/asistente/registro")
public class Registro extends SERVLET_ASISTENTE {
	private static final long serialVersionUID = 1L;
       	
    /**
     * @see HttpServlet#HttpServlet()
     */
    public Registro() {
        super();
    }

	/**
	 * @throws ParseException 
	 * @throws FailingHttpStatusCodeException 
	 * @see HttpServlet#doGet(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void execute(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException, LoginException, FailingHttpStatusCodeException, ParseException {
		String mensaje[] = {""};

		if (!Util.getBoolean(request, "confirmed")) {
			throw new RuntimeException("Login not confirmed");
		} else {
			String req_login = request.getParameter("login");
			final String login = req_login == null ? "" : req_login.trim().toLowerCase(java.util.Locale.ROOT);
			// El login forma parte del nombre de un fichero: no eliminar caracteres
			// silenciosamente porque eso puede cambiar la identidad elegida.
			if (!login.matches("[a-z0-9][a-z0-9._-]{0,49}") || login.endsWith(".") || login.endsWith("-")) {
				throw new LoginException("Invalid username. Use 1-50 characters: a-z, 0-9, dot, underscore or hyphen; it must start with a letter or number.");
			}
			String ilogin = request.getParameter("ilogin");
			String ipassword = request.getParameter("ipassword");
			
			if (login.length() == 0) {
				throw new LoginException(Util.getTexto(request.getLocale().getLanguage(), "messages.user_already_exists"));
			}
	
			new Navegador(false, ilogin, ipassword, request) {
				@Override
				protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
					Usuario usuario = null;
					try {
						int jornada_actual = obtener_jornada_json(navegador);

						Object document = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/current");
						LinkedHashMap<String, Object> datos = JsonPath.read(document, "$");
						Integer tid = JSONUtil.getInteger(datos, "team.id");
						if (tid == null) {
							throw new LoginException("Error when logging in to Sokker: user has no team");
						}

						// Sokker credentials have already been authenticated by Navegador.
						// Only now is the verified team identity used to find an existing account.
						if (UsuarioBO.leer_usuario(login, false) != null) {
							throw new LoginException(Util.getTexto(request.getLocale().getLanguage(), "messages.user_already_exists"));
						}

						List<String> cuentas_equipo = UsuarioBO.obtener_logins_por_tid(tid);
						String login_anterior = null;
						long version_cuenta = 0L;
						if (cuentas_equipo.isEmpty()) {
							usuario = new Usuario(tid, null);
							usuario.inicializar();
							usuario.setLocale(request.getLocale().getLanguage());
							usuario.setLogin(login);
						} else {
							// Reuse the newest account for this team, retaining its user_id,
							// settings, training history, extensions and scout relationships.
							login_anterior = cuentas_equipo.get(0);
							version_cuenta = UsuarioBO.obtener_ultima_actualizacion(login_anterior);
							usuario = UsuarioBO.leer_usuario(login_anterior, true);
							if (usuario == null) {
								throw new IOException("Existing team account could not be loaded: " + login_anterior);
							}
						}

						usuario.setPassword(Util.getMD5(ipassword));
						usuario.setLogin_sokker(ilogin);
						usuario.setJornada(jornada_actual - 100);	// Para recuperar del histórico de entrenamientos
						usuario.setJornada_nt(jornada_actual - 1);	// Esto es porque la NT no se actualiza al registrarte?
						usuario.setIntentos_fallidos(0);
				
_log(request, "");

						List<Jugador> jugadores_actualizados = AsistenteBO.actualizar_equipo(usuario,
								jornada_actual, getAjuste_edad(), true, navegador, navegador, Long.valueOf(version_cuenta));
						if (login_anterior != null) {
							// Rename only after the complete team/account update commits. If that
							// update fails, the existing login remains usable and unchanged.
							long updatedVersion = UsuarioBO.obtener_ultima_actualizacion(login_anterior);
							UsuarioBO.renombrar_cuenta(login_anterior, login, tid, updatedVersion);
							usuario.setLogin(login);
							SERVLET_ASISTENTE._log_linea("_REGISTRO", "Renamed account " + login_anterior + " to " + login + " for team " + tid);
						}
						AsistenteDAO.obtener_datos_NT(navegador, usuario);
					
						request.getSession().setAttribute("usuario", usuario);
						mensaje[0] = "registered";
					} catch (Exception e) {
						mensaje[0] = "Error connecting to Sokker: " + e.toString();
						e.printStackTrace();

						StringWriter sw = new StringWriter();
						e.printStackTrace(new PrintWriter(sw));
						SERVLET_ASISTENTE._log_linea("_EXCEPTIONS", "__TID: " + (usuario == null ? "?" : usuario.getDef_tid()) + " -> " + sw.toString() + "\n");
					}
				}
			};
		}
		
		if (mensaje[0].startsWith("Error connecting")) FlashMessage.error(request, "/asistente", mensaje[0]);
		else FlashMessage.success(request, "/asistente", mensaje[0]);
		response.sendRedirect(request.getContextPath() + "/asistente");
	}

	/**
	 * @see HttpServlet#doPost(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doPost(request, response);
	}
}

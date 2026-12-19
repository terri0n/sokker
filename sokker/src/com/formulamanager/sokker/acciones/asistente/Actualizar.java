package com.formulamanager.sokker.acciones.asistente;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.MalformedURLException;
import java.text.ParseException;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.FlashMessage;
import com.formulamanager.sokker.auxiliares.SystemUtil;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.NtBotUpdater;
import com.formulamanager.sokker.bo.NtdbBO;
import com.formulamanager.sokker.entity.Usuario;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;

/**
 * Actualiza los jugadores del equipo
 */
@WebServlet("/asistente/actualizar")
public class Actualizar extends SERVLET_ASISTENTE {
	private static final long serialVersionUID = 1L;
       	
    /**
     * @see HttpServlet#HttpServlet()
     */
    public Actualizar() {
        super();
    }

	/**
	 * @throws ParseException 
	 * @throws FailingHttpStatusCodeException 
	 * @see HttpServlet#doGet(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void execute(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException, LoginException, FailingHttpStatusCodeException, ParseException {
		String mensaje[] = {""};
		
		if (login(request)) {
			Usuario usuario = getUsuario(request);
			final Integer tid_actualizacion = usuario.getDef_tid();

			if (!Util.getBoolean(request, "confirmed") && tid_actualizacion > NtdbBO.MAX_ID_SELECCION) {
				throw new RuntimeException("Login not confirmed");
			} else {
				String ilogin = tid_actualizacion < NtdbBO.MAX_ID_SELECCION && !Util.getBoolean(request, "confirmed") ? SystemUtil.getVar(SystemUtil.LOGIN) : request.getParameter("ilogin");
				String ipassword = tid_actualizacion < NtdbBO.MAX_ID_SELECCION && !Util.getBoolean(request, "confirmed") ? SystemUtil.getVar(SystemUtil.PASSWORD) : request.getParameter("ipassword");
	
				try {
					new Navegador(true, ilogin, ipassword, request) {
						@Override
						protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
						try {						
							int jornada_actual = obtener_jornada_json(navegador);
								
		_log(request, "");
								
							// Actualizo el login/password por si han cambiado.
							String passwordCodificada = Util.getMD5(ipassword);
							boolean passwordActualizada = tid_actualizacion > NtdbBO.MAX_ID_SELECCION
									&& !passwordCodificada.equals(usuario.getPassword());
							if (tid_actualizacion > NtdbBO.MAX_ID_SELECCION) {
								usuario.setLogin_sokker(ilogin);
								usuario.setPassword(passwordCodificada);
								usuario.setActualizacion_automatica(null);
							}

							// Si otra petición ha cambiado la selección mientras cargábamos Sokker, no actualizamos un destino distinto.
							if (!tid_actualizacion.equals(usuario.getDef_tid())) {
								throw new IOException("Selected team changed while update was running");
							}

							AsistenteBO.actualizar_equipo(usuario, jornada_actual, getAjuste_edad(), false, navegador, navegador);

							if (tid_actualizacion < NtdbBO.MAX_ID_SELECCION) {
								NtBotUpdater.programar(tid_actualizacion, jornada_actual);
							}

							mensaje[0] = passwordActualizada ? "updated_credentials" : "updated";
						} catch (Exception e) {
							FlashMessage.error(request, "/asistente", getUpdateErrorMessage(e));
							mensaje[0] = "";
							e.printStackTrace();

							StringWriter sw = new StringWriter();
							e.printStackTrace(new PrintWriter(sw));
							SERVLET_ASISTENTE._log_linea("_EXCEPTIONS", "__TID: " + tid_actualizacion + " -> " + sw.toString() + "\n");
						}
						}
					};
				} catch (FailingHttpStatusCodeException e) {
						FlashMessage.error(request, "/asistente",
								Util.getTexto(request.getLocale().getLanguage(), "messages.update_error"));
						mensaje[0] = "";
						e.printStackTrace();
					}
			}
		}

		if (!mensaje[0].isEmpty()) FlashMessage.success(request, "/asistente", mensaje[0]);
		response.sendRedirect(request.getContextPath() + "/asistente");
	}

	/**
	 * Preserve Sokker's response details for the user instead of replacing them
	 * with the generic update_error message. This action's failing operations
	 * are all part of the remote update flow; credentials are never included.
	 */
	private static String getUpdateErrorMessage(Exception error) {
		Throwable cause = error;
		while (cause.getCause() != null && cause.getCause() != cause) {
			cause = cause.getCause();
		}
		if (cause instanceof SokkerApiHttp.HttpStatusException) {
			SokkerApiHttp.HttpStatusException http = (SokkerApiHttp.HttpStatusException) cause;
			String body = http.getResponseBody();
			if (body == null || body.trim().isEmpty()) body = "(empty response)";
			if (body.length() > 1500) body = body.substring(0, 1500) + " [truncated]";
			return "Sokker API error (HTTP " + http.getStatusCode() + "): " + body;
		}
		if (cause instanceof FailingHttpStatusCodeException) {
			FailingHttpStatusCodeException http = (FailingHttpStatusCodeException) cause;
			return "Sokker returned HTTP " + http.getStatusCode() + ": " + safeMessage(http.getMessage());
		}
		if (cause instanceof IOException) {
			return "Sokker communication error: " + safeMessage(cause.getMessage());
		}
		if (cause instanceof LoginException) {
			return safeMessage(cause.getMessage());
		}
		return "Sokker update failed (" + cause.getClass().getSimpleName() + "): "
				+ safeMessage(cause.getMessage());
	}

	private static String safeMessage(String message) {
		if (message == null || message.trim().isEmpty()) return "No additional details";
		String safe = message.replaceAll("(?i)(password|ipassword|token|authorization|cookie)(\\\\s*[:=]\\\\s*)[^,;\\\\s]+", "$1$2[redacted]");
		return safe.length() > 1500 ? safe.substring(0, 1500) + " [truncated]" : safe;
	}

	/**
	 * @see HttpServlet#doPost(HttpServletRequest request, HttpServletResponse response)
	 */
	protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		doPost(request, response);
	}
}

package com.formulamanager.sokker.auxiliares;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.acciones.asistente.Login;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.LoginIpPenaltyDAO;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;

public abstract class SERVLET_ASISTENTE extends HttpServlet {
	private static final long serialVersionUID = 1L;

	protected boolean login(HttpServletRequest request) {
		return getUsuario(request) != null;
	}
	
	protected Usuario getUsuario(HttpServletRequest request) {
		Usuario usuario = (Usuario)request.getSession().getAttribute("usuario");
		if (usuario != null && request.getAttribute("former_club_sharing_preference_refreshed") == null) {
			request.setAttribute("former_club_sharing_preference_refreshed", Boolean.TRUE);
			UsuarioBO.refrescar_preferencia_compartir_entrenamiento(usuario);
		}
		return usuario;
	}

	protected boolean admin(HttpServletRequest request) {
		return login(request) && request.getSession().getAttribute("admin") != null;
	}

	protected void setAdmin(boolean b, HttpServletRequest request) {
		request.getSession().setAttribute("admin", true);
	}

	protected String getIP(HttpServletRequest request) {
		// The browser normally supplies the public IP asynchronously via /servlet/ip.
		// Login must not fail when that lookup is blocked, delayed or unavailable.
		Object sessionIp = request.getSession().getAttribute("ip");
		if (sessionIp instanceof String) {
			String ip = ((String) sessionIp).trim();
			if (ip.length() > 0 && !"unknown".equalsIgnoreCase(ip)) return ip;
		}

		// Do not fall back to getRemoteAddr(): in production Tomcat may see only
		// Cloudflare's shared proxy address, which would penalize unrelated users.
		// If the browser lookup is unavailable, skip IP-based penalties for this request.
		return null;
	}

	protected void _log(HttpServletRequest request, String linea) throws IOException {
		File file = new File(SystemUtil.getLogsPath().replaceAll("[/\\\\]+$", ""));
		if (!file.exists()) {
			file.mkdirs();
		}
		
		linea = new SimpleDateFormat("dd/MM/yy HH:mm").format(new Date()) + "\t" + 
				getIP(request) + "\t" +
				(getUsuario(request) != null ? (
						getUsuario(request).getLogin() + "\t" + 
						getUsuario(request).getDef_tid() + "\t"
				) : "(sin usuario)\t") +
				getClass().getSimpleName() + "\t" + 
				linea + "\r\n";
		String LOG = SystemUtil.getLogsPath() + "_" + (getUsuario(request) == null ? "_NTDB" : getUsuario(request).getLogin()) + ".log";
		
		file = new File(LOG);
		if (!file.exists()) {
			System.out.println(file.getAbsolutePath());
			file.createNewFile();
		}
		
		try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(file, true))) {
			bos.write(linea.getBytes());
		}
	}

	public static void _log_linea(String login, String linea) throws IOException {
		linea = new SimpleDateFormat("dd/MM/yy HH:mm").format(new Date()) + "\t" + linea + "\r\n";

		// Test-user logins contain a path separator (for example "prueba/112023").
		// They must remain a single log file name, not create nested directories.
		String safeLogin = login == null ? "_unknown"
				: login.replaceAll("[\\\\/:*?\\\"<>|\\p{Cntrl}]", "_");
		if (safeLogin.length() == 0) safeLogin = "_unknown";
		File file = new File(SystemUtil.getLogsPath(), "_" + safeLogin + ".log");
		File parent = file.getParentFile();
		if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
			throw new IOException("Cannot create log directory: " + parent);
		}
		if (!file.exists() && !file.createNewFile()) {
			throw new IOException("Cannot create log file: " + file);
		}
		
		try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(file, true))) {
			bos.write(linea.getBytes());
		}
	}

	/**
	 * Writes an exception and its complete cause/suppressed-exception chain to the
	 * assistant exception log. Exception messages are bounded so remote response
	 * bodies cannot overwhelm the log and hide the useful stack frames.
	 */
	public static void log_exception(String context, Throwable error) throws IOException {
		if (error == null) return;
		StringBuilder details = new StringBuilder();
		details.append(context == null ? "Unhandled exception" : context).append("\n");
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
		append_exception(details, error, "", seen);
		_log_linea("_EXCEPTIONS", details.toString());
	}

	private static void append_exception(StringBuilder details, Throwable error, String prefix,
			Set<Throwable> seen) {
		if (error == null) return;
		if (!seen.add(error)) {
			details.append(prefix).append("[Cyclic exception reference]\n");
			return;
		}
		details.append(prefix).append(error.getClass().getName());
		String message = error.getMessage();
		if (message != null && !message.isEmpty()) {
			message = message.replaceAll("(?i)(password|passwd|token|access_token|refresh_token|cookie|authorization)(\\s*[=:]\\s*)[^\\s&;,]+", "$1$2[REDACTED]");,]+", "$1$2[REDACTED]");
			message = message.replaceAll("(?i)(https?://[^:/\\s]+:)[^@/\\s]+@", "$1[REDACTED]@");
			details.append(": ").append(message.length() > 2000 ? message.substring(0, 2000) + "... [truncated]" : message);
		}
		details.append("\n");
		for (StackTraceElement frame : error.getStackTrace()) {
			details.append("\tat ").append(frame).append("\n");
		}
		for (Throwable suppressed : error.getSuppressed()) {
			details.append("Suppressed: ");
			append_exception(details, suppressed, "\t", seen);
		}
		if (error.getCause() != null) {
			details.append("Caused by: ");
			append_exception(details, error.getCause(), "", seen);
		}
	}

	@Override
	protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
		try {
			// 05/08/2021: lo deshabilito porque está dando problemas en Opera
//			if (getIP(request) == null && !(this instanceof Logout)) {
//				response.sendRedirect(request.getContextPath() + "/asistente?error=1&mensaje=session_expired");
//			} else {
				execute(request, response);
//			}
		} catch (LoginException | FailingHttpStatusCodeException | ParseException | IOException e) {
			if (e instanceof LoginExceptionExt) {
				// Error al acceder a Sokker: contraseña errónea, usuario baneado, sin equipo, en bancarrota...
				synchronized (request.getSession().getServletContext()) {
					String ip = getIP(request);
					int penalizacion = this instanceof Login ? 1 : 4;
					int penalizacionActual = 0;
					if (ip != null) {
						penalizacionActual = LoginIpPenaltyDAO.incrementApplication(ip, penalizacion);
					} else {
						_log_linea("_BLOQUEO", "No se pudo determinar la IP para aplicar penalización");
					}

					LoginExceptionExt ex = (LoginExceptionExt)e;
					// Registramos el error si se ha escrito un usuario, sin conservar la contraseña enviada.
					if (ex.getUsuario() != null) {
						_log_linea(ex.getUsuario(), ex.getMessage());
					}

					if (penalizacionActual >= 8) {
						Usuario usuario = getUsuario(request);
_log(request, "IP deshabilitada: " + ip);
_log_linea("_BLOQUEO", "IP deshabilitada: " + ip + (usuario == null ? "" : " " + usuario.getLogin()));
						request.getSession().invalidate();
					}
				}
			}
			
			try {
				Usuario usuario = getUsuario(request);
				log_exception("Servlet " + getClass().getSimpleName() + " failed"
						+ (usuario == null ? "" : " for user " + usuario.getLogin()), e);
			} catch (IOException logError) {
				logError.printStackTrace();
			}
			String message = e.getMessage();
			if (e instanceof IOException && (message == null || message.trim().isEmpty())) {
				message = e.getClass().getSimpleName();
			}
			if (e instanceof SokkerApiHttp.HttpStatusException) {
				SokkerApiHttp.HttpStatusException http = (SokkerApiHttp.HttpStatusException) e;
				String body = SokkerApiHttp.safeResponseBody(http.getResponseBody(), 1500);
				message = "Sokker API error (HTTP " + http.getStatusCode() + "): " + body;
			}
			FlashMessage.error(request, "/asistente", message == null ? "Sokker request failed" : message);
			response.sendRedirect(request.getContextPath() + "/asistente");
		}
	}
	
	protected abstract void execute(HttpServletRequest req, HttpServletResponse resp) throws LoginException, ServletException, IOException, FailingHttpStatusCodeException, ParseException;
}

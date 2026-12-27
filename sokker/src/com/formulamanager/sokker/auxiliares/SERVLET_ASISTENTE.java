package com.formulamanager.sokker.auxiliares;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
	 * Aggregates equivalent exceptions in the assistant exception log.
	 * An exception is equivalent when its root type, normalized message and
	 * first source frame (class, method and line) are identical.
	 */
	public static synchronized void log_exception(String context, Throwable error) throws IOException {
		if (error == null) return;

		StringBuilder details = new StringBuilder();
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
		append_exception(details, error, "", seen);

		Throwable rootCause = root_cause(error);
		String exceptionType = rootCause.getClass().getName();
		String exceptionMessage = normalize_exception_message(rootCause.getMessage());
		StackTraceElement source = first_source_frame(rootCause);
		String sourceKey = source == null ? "(no source frame)"
				: source.toString();
		String signature = exceptionType + "|" + exceptionMessage + "|" + sourceKey;

		File logFile = new File(SystemUtil.getLogsPath(), "__EXCEPTIONS.log");
		File parent = logFile.getParentFile();
		if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
			throw new IOException("Cannot create exception log directory: " + parent);
		}

		Map<String, ExceptionGroup> groups = new LinkedHashMap<String, ExceptionGroup>();
		StringBuilder legacy = new StringBuilder();
		if (logFile.isFile()) {
			String existing = new String(Files.readAllBytes(logFile.toPath()), Charset.defaultCharset());
			read_exception_groups(existing, groups, legacy);
		}

		ExceptionGroup group = groups.get(signature);
		String now = new SimpleDateFormat("dd/MM/yy HH:mm:ss").format(new Date());
		if (group == null) {
			group = new ExceptionGroup(signature, now, now, context, details.toString());
			groups.put(signature, group);
		} else {
			group.lastSeen = now;
			group.occurrences++;
		}
		add_scope(group, context);

		StringBuilder output = new StringBuilder();
		if (legacy.length() > 0) {
			output.append(legacy);
			if (legacy.charAt(legacy.length() - 1) != '\n') output.append('\n');
		}
		for (ExceptionGroup item : groups.values()) {
			append_group(output, item);
		}

		Path temp = Files.createTempFile(parent == null ? logFile.toPath().toAbsolutePath().getParent()
				: parent.toPath(), "__EXCEPTIONS", ".tmp");
		try {
			Files.write(temp, output.toString().getBytes(Charset.defaultCharset()));
			try {
				Files.move(temp, logFile.toPath(), StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.ATOMIC_MOVE);
			} catch (java.nio.file.AtomicMoveNotSupportedException e) {
				Files.move(temp, logFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	private static final class ExceptionGroup {
		final String signature;
		final String firstSeen;
		String lastSeen;
		int occurrences = 1;
		final String context;
		final String details;
		final Set<String> tids = new LinkedHashSet<String>();
		final Set<String> pids = new LinkedHashSet<String>();

		ExceptionGroup(String signature, String firstSeen, String lastSeen, String context, String details) {
			this.signature = signature;
			this.firstSeen = firstSeen;
			this.lastSeen = lastSeen;
			this.context = context == null ? "" : context;
			this.details = details == null ? "" : details;
		}
	}

	private static String normalize_exception_message(String message) {
		if (message == null) return "";
		String normalized = message.replace('\r', ' ').replace('\n', ' ');
		normalized = normalized.replaceAll("(?i)(password|passwd|token|access_token|refresh_token|cookie|authorization)(\\s*[=:]\\s*)[^\\s&;,]+", "$1$2[REDACTED]");
		normalized = normalized.replaceAll("(?i)(https?://[^:/\\s]+:)[^@/\\s]+@", "$1[REDACTED]@");
		normalized = normalized.replaceAll("(?i)\\b(PID|TID)\\s*[=:]\\s*\\d+\\b", "$1=#");
		return normalized.length() > 2000 ? normalized.substring(0, 2000) : normalized;
	}

	private static Throwable root_cause(Throwable error) {
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
		Throwable current = error;
		while (current.getCause() != null && seen.add(current)) {
			Throwable cause = current.getCause();
			if (seen.contains(cause)) break;
			current = cause;
		}
		return current;
	}

	private static StackTraceElement first_source_frame(Throwable error) {
		if (error == null) return null;
		StackTraceElement[] frames = error.getStackTrace();
		return frames == null || frames.length == 0 ? null : frames[0];
	}

	private static void add_scope(ExceptionGroup group, String context) {
		if (context == null) return;
		Matcher pid = Pattern.compile("(?i)(?:^|[^A-Za-z0-9])_*PID\\s*[=:]\\s*(\\d+)").matcher(context);
		Matcher tid = Pattern.compile("(?i)(?:^|[^A-Za-z0-9])_*TID\\s*[=:]\\s*(\\d+)").matcher(context);
		while (pid.find()) group.pids.add(pid.group(1));
		while (tid.find()) group.tids.add(tid.group(1));
	}

	private static void append_group(StringBuilder output, ExceptionGroup group) {
		String scope = group.pids.size() > 0 && group.tids.size() > 0 ? "MIXED"
				: group.pids.size() > 0 ? "PLAYER" : group.tids.size() > 0 ? "TEAM" : "GENERAL";
		output.append("[[EXCEPTION_GROUP]]\n")
				.append("Signature: ").append(group.signature).append("\n")
				.append("First seen: ").append(group.firstSeen).append("\n")
				.append("Last seen: ").append(group.lastSeen).append("\n")
				.append("Occurrences: ").append(group.occurrences).append("\n")
				.append("Scope: ").append(scope).append("\n")
				.append("Affected: ").append(group.pids.size() + group.tids.size()).append("\n")
				.append("TIDs: ").append(join_ids(group.tids)).append("\n")
				.append("PIDs: ").append(join_ids(group.pids)).append("\n")
				.append("Context: ").append(group.context.replace("\r", " ").replace("\n", " ")).append("\n")
				.append("Trace:\n").append(group.details);
		if (group.details.length() == 0 || group.details.charAt(group.details.length() - 1) != '\n') {
			output.append('\n');
		}
		output.append("[[/EXCEPTION_GROUP]]\n");
	}

	private static String join_ids(Set<String> ids) {
		StringBuilder result = new StringBuilder();
		for (String id : ids) {
			if (result.length() > 0) result.append(", ");
			result.append(id);
		}
		return result.toString();
	}

	private static void read_exception_groups(String existing, Map<String, ExceptionGroup> groups,
			StringBuilder legacy) {
		String[] lines = existing.split("\\r?\\n", -1);
		StringBuilder block = new StringBuilder();
		boolean inGroup = false;
		for (String line : lines) {
			if ("[[EXCEPTION_GROUP]]".equals(line)) {
				if (block.length() > 0) legacy.append(block);
				block.setLength(0);
				inGroup = true;
				continue;
			}
			if ("[[/EXCEPTION_GROUP]]".equals(line)) {
				ExceptionGroup parsed = parse_group(block.toString());
				if (parsed == null) {
					legacy.append("[[EXCEPTION_GROUP]]\n").append(block).append("[[/EXCEPTION_GROUP]]\n");
				} else {
					groups.put(parsed.signature, parsed);
				}
				block.setLength(0);
				inGroup = false;
				continue;
			}
			if (inGroup) block.append(line).append('\n');
			else if (line.length() > 0) legacy.append(line).append('\n');
		}
		if (block.length() > 0) {
			if (inGroup) legacy.append("[[EXCEPTION_GROUP]]\n").append(block);
			else legacy.append(block);
		}
		if (legacy.length() > 0) {
			String oldContent = legacy.toString();
			legacy.setLength(0);
			read_legacy_exception_blocks(oldContent, groups, legacy);
		}
	}

	private static ExceptionGroup parse_group(String block) {
		String[] lines = block.split("\\r?\\n", -1);
		String signature = field_value(lines, "Signature: ");
		String first = field_value(lines, "First seen: ");
		String last = field_value(lines, "Last seen: ");
		String count = field_value(lines, "Occurrences: ");
		String context = field_value(lines, "Context: ");
		if (signature == null || first == null || last == null || count == null) return null;
		int traceLine = -1;
		for (int i = 0; i < lines.length; i++) if ("Trace:".equals(lines[i])) { traceLine = i + 1; break; }
		if (traceLine < 0) return null;
		StringBuilder trace = new StringBuilder();
		for (int i = traceLine; i < lines.length; i++) {
			if (i > traceLine) trace.append('\n');
			trace.append(lines[i]);
		}
		ExceptionGroup group = new ExceptionGroup(signature, first, last, context, trace.toString());
		try { group.occurrences = Math.max(1, Integer.parseInt(count)); }
		catch (NumberFormatException e) { return null; }
		add_ids(group.tids, field_value(lines, "TIDs: "));
		add_ids(group.pids, field_value(lines, "PIDs: "));
		return group;
	}

	private static String field_value(String[] lines, String prefix) {
		for (String line : lines) if (line.startsWith(prefix)) return line.substring(prefix.length());
		return null;
	}

	private static void add_ids(Set<String> target, String values) {
		if (values == null || values.trim().length() == 0) return;
		for (String value : values.split(",")) {
			String id = value.trim();
			if (id.matches("\\d+")) target.add(id);
		}
	}

	private static void read_legacy_exception_blocks(String content, Map<String, ExceptionGroup> groups,
			StringBuilder unparsed) {
		String[] lines = content.split("\\r?\\n", -1);
		StringBuilder block = new StringBuilder();
		for (String line : lines) {
			if (line.matches("^\\d{2}/\\d{2}/\\d{2} \\d{2}:\\d{2}\\t.*")) {
				if (block.length() > 0 && !add_legacy_group(block.toString(), groups)) unparsed.append(block);
				block.setLength(0);
			}
			block.append(line).append('\n');
		}
		if (block.length() > 0 && !add_legacy_group(block.toString(), groups)) unparsed.append(block);
	}

	private static boolean add_legacy_group(String block, Map<String, ExceptionGroup> groups) {
		String[] lines = block.split("\\r?\\n", -1);
		if (lines.length < 2) return false;
		String header = lines[0];
		int tab = header.indexOf('\t');
		if (tab < 0) return false;
		String timestamp = header.substring(0, tab);
		String context = header.substring(tab + 1);
		int exceptionLine = -1;
		String exceptionText = null;
		Pattern exceptionPattern = Pattern.compile("([\\w.$]+(?:Exception|Error|Throwable))(?::\\s*(.*))?$");
		Matcher inlineException = exceptionPattern.matcher(context);
		if (inlineException.find()) {
			exceptionText = inlineException.group(1)
					+ (inlineException.group(2) == null ? "" : ": " + inlineException.group(2));
			context = context.substring(0, inlineException.start()).trim();
		} else {
			for (int i = 1; i < lines.length; i++) {
				if (exceptionPattern.matcher(lines[i]).matches()) {
					exceptionLine = i;
					break;
				}
			}
			if (exceptionLine < 0) return false;
			exceptionText = lines[exceptionLine];
		}

		Matcher exception = exceptionPattern.matcher(exceptionText);
		if (!exception.matches()) return false;
		String type = exception.group(1);
		String message = exception.group(2) == null ? "" : exception.group(2);
		String frame = "(no source frame)";
		for (int i = exceptionLine < 0 ? 1 : exceptionLine + 1; i < lines.length; i++) {
			if (lines[i].startsWith("\tat ")) {
				frame = lines[i].substring(4);
				break;
			}
		}
		String signature = type + "|" + normalize_exception_message(message) + "|" + frame;
		StringBuilder details = new StringBuilder(exceptionText).append('\n');
		for (int i = exceptionLine < 0 ? 1 : exceptionLine + 1; i < lines.length; i++) {
			if (lines[i].length() > 0) details.append(lines[i]).append('\n');
		}
		ExceptionGroup group = groups.get(signature);
		if (group == null) {
			group = new ExceptionGroup(signature, timestamp, timestamp, context, details.toString());
			groups.put(signature, group);
		} else {
			group.lastSeen = timestamp;
			group.occurrences++;
		}
		add_scope(group, context);
		return true;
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
			message = normalize_exception_message(message);
			details.append(": ").append(message);
		}
		details.append('\n');
		for (StackTraceElement frame : error.getStackTrace()) {
			details.append("\tat ").append(frame).append('\n');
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
						String loginMessage = ex.isInvalidCredentials()
								? Util.getTexto(request.getLocale().getLanguage(), "messages.login_error")
								: ex.getMessage();
						_log_linea(ex.getUsuario(), loginMessage);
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
						+ (usuario == null ? "" : " for user " + usuario.getLogin()
								+ ", TID=" + usuario.getDef_tid()), e);
			} catch (IOException logError) {
				logError.printStackTrace();
			}
			String message = e.getMessage();
			if (e instanceof LoginExceptionExt && ((LoginExceptionExt) e).isInvalidCredentials()) {
				message = Util.getTexto(request.getLocale().getLanguage(), "messages.login_error");
			}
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
		} catch (ServletException | RuntimeException e) {
			Throwable cause = e.getCause() == null ? e : e.getCause();
			try {
				Usuario usuario = getUsuario(request);
				log_exception("Servlet " + getClass().getSimpleName() + " failed"
						+ (usuario == null ? "" : " for user " + usuario.getLogin()
								+ ", TID=" + usuario.getDef_tid()), cause);
			} catch (IOException logError) {
				logError.printStackTrace();
			}
			if (!response.isCommitted()) {
				response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
			}
		}
	}
	
	protected abstract void execute(HttpServletRequest req, HttpServletResponse resp) throws LoginException, ServletException, IOException, FailingHttpStatusCodeException, ParseException;
}

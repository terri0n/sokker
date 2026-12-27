package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.text.ParseException;
import java.util.Arrays;
import java.util.LinkedHashMap;

import javax.security.auth.login.LoginException;
import javax.servlet.http.HttpServletRequest;

import org.apache.http.conn.HttpHostConnectException;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.FactorxBO;
import com.formulamanager.sokker.entity.Usuario;
import com.gargoylesoftware.htmlunit.BrowserVersion;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.HttpMethod;
import com.gargoylesoftware.htmlunit.Page;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.WebRequest;
import com.gargoylesoftware.htmlunit.util.NameValuePair;
import com.gargoylesoftware.htmlunit.xml.XmlPage;
import com.jayway.jsonpath.Configuration;

public abstract class Navegador {
	public static final String USER_AGENT = "Sokker Asistente (+https://raqueto.com/sokker/asistente)";
	public static final String SOKKER_CLIENT_HEADER = "X-Sokker-Client";
	public static final String SOKKER_CLIENT_KEY = "skc_bae02f2686bf9038d248";

	protected HttpServletRequest request;
	private Integer jornada;
	private Usuario usuario;
	private boolean incrementar_edad;
	private int ajuste_edad;

	// Crea un navegador sin hacer login en Sokker
	public Navegador() throws FailingHttpStatusCodeException, MalformedURLException, LoginException, IOException, ParseException {
		WebClient navegador = null;
		try {
			navegador = crear_navegador();
			execute(navegador);
		} finally {
			if (navegador != null) {
				navegador.close();
			}
		}
	}
	
	public Navegador(HttpServletRequest request) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
		this(false, request);
	}

	public Navegador(boolean xml, HttpServletRequest request) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
		this(xml, SystemUtil.getVar(SystemUtil.LOGIN), SystemUtil.getVar(SystemUtil.PASSWORD), request);
	}

	public Navegador(boolean xml, String login, String password, HttpServletRequest request) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
		this.request = request;

		WebClient navegador = null;
		try {
			navegador = xml ? hacer_login_xml(login, password) : hacer_login(login, password);
			execute(navegador);
		} finally {
			if (navegador != null) {
				navegador.close();
			}
		}
	}

	protected abstract void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException;

	/**
	 * Serializa las credenciales como JSON real. La concatenación directa rompe
	 * el cuerpo si la contraseña contiene comillas, barras inversas o controles.
	 */
	static String crear_cuerpo_login(String login, String password) throws LoginException {
		if (login == null || login.isEmpty()) {
			throw new LoginException("Sokker login is empty");
		}
		if (password == null || password.isEmpty()) {
			throw new LoginException("Sokker password is empty");
		}

		LinkedHashMap<String, Object> payload = new LinkedHashMap<String, Object>();
		payload.put("login", login);
		payload.put("password", password);
		payload.put("remember", Boolean.FALSE);
		return Configuration.defaultConfiguration().jsonProvider().toJson(payload);
	}

	public WebClient hacer_login(String login, String password) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException {
		WebClient navegador = crear_navegador();

		try {
			SokkerApiHttp.login(navegador, AsistenteBO.SOKKER_URL + "/api/auth/login", login, password);
		} catch (SokkerApiHttp.HttpStatusException e) {
			navegador.close();
			if (SokkerApiHttp.isInvalidCredentialsResponse(e.getStatusCode(), e.getResponseBody())) {
				throw new LoginExceptionExt("messages.login_error", login, true);
			}
			throw e;
		} catch (IOException e) {
			navegador.close();
			throw e;
		}

		return navegador;
	}

	static void startXmlSession(WebClient navegador, String baseUrl, String login, String password)
			throws IOException, LoginException {
		WebRequest peticion = new WebRequest(new URL(baseUrl + "/start.php?session=xml"), HttpMethod.POST);
		peticion.setRequestParameters(Arrays.asList(
				new NameValuePair("ilogin", login),
				new NameValuePair("ipassword", password)));

		String respuesta = navegador.getPage(peticion).getWebResponse().getContentAsString().trim();
		if (!respuesta.startsWith("OK")) {
			throw new LoginException(describir_error_login_xml(respuesta));
		}
	}

	/**
	 * Error codes documented by Sokker's XML interface at /xmlinfo.
	 * These codes belong to XML-session authentication and must not be
	 * confused with numeric errors returned by /api/auth/login.
	 */
	static String describir_error_login_xml(String respuesta) {
		java.util.regex.Matcher matcher = java.util.regex.Pattern
				.compile("FAILED\\s+errorno\\s*=\\s*(\\d+)", java.util.regex.Pattern.CASE_INSENSITIVE)
				.matcher(respuesta == null ? "" : respuesta);
		if (!matcher.find()) {
			return "Could not open the Sokker XML session: " + (respuesta == null || respuesta.isEmpty() ? "(empty response)" : respuesta);
		}
		String code = matcher.group(1);
		String reason;
		switch (code) {
		case "1": reason = "bad password"; break;
		case "3": reason = "user has no team"; break;
		case "4": reason = "user is banned"; break;
		case "5": reason = "user is bankrupt"; break;
		default: reason = "unknown authentication error"; break;
		}
		return "Could not open the Sokker XML session (error " + code + ": " + reason + ")";
	}

	public static BrowserVersion createBrowserVersion() {
		BrowserVersion version = BrowserVersion.CHROME.clone();
		version.setUserAgent(USER_AGENT);
		return version;
	}

	public static WebClient createSokkerWebClient() {
		WebClient navegador = new WebClient(createBrowserVersion());
		configureSokkerWebClient(navegador);
		return navegador;
	}

	private static void configureSokkerWebClient(WebClient navegador) {
		navegador.addRequestHeader(SOKKER_CLIENT_HEADER, SOKKER_CLIENT_KEY);
		navegador.getOptions().setJavaScriptEnabled(false);
		navegador.getOptions().setCssEnabled(false);
		navegador.getOptions().setUseInsecureSSL(true);
		// Bound in-flight Sokker requests so context shutdown can interrupt background work.
		navegador.getOptions().setTimeout(20000);
	}

	private WebClient crear_navegador() {
		WebClient navegador = new WebClient(createBrowserVersion()) {
			private static final long serialVersionUID = 1L;
			private XmlPage paginaJuniors;
			private XmlPage paginaEntrenadores;

			@SuppressWarnings("unchecked")
			@Override
			public <P extends Page> P getPage(String url) throws IOException, FailingHttpStatusCodeException, MalformedURLException {
				XmlPage paginaJson = SokkerPlayerXmlCompat.getXmlPage(this, url);
				if (paginaJson != null) {
					return (P) paginaJson;
				}

				paginaJson = SokkerXmlCompat.getXmlPage(this, url);
				if (paginaJson != null) {
					return (P) paginaJson;
				}

				if ((AsistenteBO.SOKKER_URL + "/xml/juniors.xml").equals(url)) {
					if (paginaJuniors != null) {
						return (P) paginaJuniors;
					}

					paginaJuniors = SokkerJuniorsXmlCompat.getXmlPage(this, url);
					if (paginaJuniors == null) {
						throw new IOException("Junior data must be loaded from /api/junior");
					}
					return (P) paginaJuniors;
				}

				if ((AsistenteBO.SOKKER_URL + "/xml/trainers.xml").equals(url)) {
					if (paginaEntrenadores != null) {
						return (P) paginaEntrenadores;
					}

					paginaEntrenadores = SokkerTrainerXmlCompat.getXmlPage(this, url);
					if (paginaEntrenadores == null) {
						throw new IOException("Trainer data must be loaded from /api/trainer");
					}
					return (P) paginaEntrenadores;
				}
				Page pagina = super.getPage(url);
				if (url != null && url.startsWith(AsistenteBO.SOKKER_URL + "/xml/")
						&& !(pagina instanceof XmlPage)) {
					logUnexpectedXmlResponse(url, pagina);
					throw new IOException("Expected XML response from " + url
							+ " but received HTTP " + pagina.getWebResponse().getStatusCode()
							+ " (" + pagina.getWebResponse().getContentType() + ")");
				}
				return (P) pagina;
			}
		};
		configureSokkerWebClient(navegador);
		
		return navegador;
	}
	
	/**
	 * Abre primero la sesión JSON para obtener el contexto actual y después autentica XML de forma independiente.
	 */
	@SuppressWarnings("unchecked")
	public WebClient hacer_login_xml(String login, String password) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException {
		WebClient navegador = hacer_login(login, password);
		try {
			// La sesión XML es independiente de la autenticación JSON y debe abrirse explícitamente.
			startXmlSession(navegador, AsistenteBO.SOKKER_URL, login, password);
		} catch (IOException | LoginException e) {
			navegador.close();
			throw e;
		}
		LinkedHashMap<String, Object> actual = (LinkedHashMap<String, Object>) JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/current");
		Integer tid = JSONUtil.getInteger(actual, "team.id");
		if (tid == null) {
			throw new LoginExceptionExt("Error when logging in to Sokker: user has no team", login);
		}

		setUsuario(new Usuario(tid, null));
		return navegador;
	}

	/**
	 * Keeps the original response when Sokker serves HTML for a legacy XML URL.
	 * The diagnostic is deliberately best-effort: logging must never hide the
	 * original XML response error or turn it into a different failure.
	 */
	private static void logUnexpectedXmlResponse(String url, Page page) {
		try {
			String response = page.getWebResponse().getContentAsString();
			final int maxLength = 65536;
			boolean truncated = response != null && response.length() > maxLength;
			if (truncated) response = response.substring(0, maxLength);
			StringBuilder detail = new StringBuilder(512);
			detail.append("Sokker returned a non-XML response for ").append(url)
				.append("\r\nHTTP status: ").append(page.getWebResponse().getStatusCode())
				.append("\r\nContent-Type: ").append(page.getWebResponse().getContentType())
				.append("\r\nResponse body:\r\n")
				.append(response == null ? "(empty)" : response);
			if (truncated) detail.append("\r\n[Response truncated after ")
					.append(maxLength).append(" characters]");
			SERVLET_ASISTENTE._log_linea("EXCEPCIONES", detail.toString());
		} catch (Exception loggingError) {
			// Preserve the original non-XML response failure if diagnostics cannot be written.
			System.err.println("Unable to log unexpected Sokker XML response: " + loggingError);
		}
	}

	// Intenta acceder a una url hasta 3 veces
	public static XmlPage getXmlPage(WebClient navegador, String url) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		XmlPage paginaJson = SokkerPlayerXmlCompat.getXmlPage(navegador, url);
		if (paginaJson != null) {
			return paginaJson;
		}

		paginaJson = SokkerJuniorsXmlCompat.getXmlPage(navegador, url);
		if (paginaJson != null) {
			return paginaJson;
		}

		paginaJson = SokkerXmlCompat.getXmlPage(navegador, url);
		if (paginaJson != null) {
			return paginaJson;
		}

		int intentos = 0;
		Exception ex;
		
		do {
			try {
				Page pagina = navegador.getPage(url);
				if (pagina instanceof XmlPage) {
					return (XmlPage) pagina;
				}
				logUnexpectedXmlResponse(url, pagina);
				throw new IOException("Expected XML response from " + url
						+ " but received HTTP " + pagina.getWebResponse().getStatusCode()
						+ " (" + pagina.getWebResponse().getContentType() + ")");
			} catch (HttpHostConnectException e) {
				e.printStackTrace();
				ex = e;
				intentos++;
			}
		} while (intentos < 3);
		
		throw new IOException("Unable to connect to Sokker after 3 attempts: " + ex.getMessage(), ex);
	}

	public Integer obtener_edicion(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		return FactorxBO.getEdicion(obtener_jornada(navegador));
	}
	
	/**
	 * Mantiene el nombre histórico del método, pero la jornada se obtiene de /api/current.
	 */
	public Integer obtener_jornada(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		return obtener_jornada_json(navegador);
	}

	public static Integer calcular_jornada_actual(LinkedHashMap<String, Object> actual) throws IOException {
		if (actual == null) {
			throw new IOException("Incomplete /api/current payload: missing root object");
		}
		Integer week = JSONUtil.getInteger(actual, "today.week");
		Integer dia = JSONUtil.getInteger(actual, "today.day");
		if (week == null || dia == null) {
			throw new IOException("Incomplete /api/current payload: missing today.week or today.day");
		}
		return week - (dia >= 5 ? 0 : 1);
	}

	/**
	 * Ajuste entre la edad que devuelve Sokker hoy y la edad que corresponde
	 * a la jornada de entrenamiento que estamos guardando. El cumpleaños de
	 * temporada ocurre el sábado: hasta el miércoles seguimos guardando el
	 * entrenamiento del jueves anterior, por lo que hay que restar un año.
	 * Se conserva la corrección histórica del jueves de la última jornada.
	 */
	public static int calcular_ajuste_edad(LinkedHashMap<String, Object> actual) throws IOException {
		int jornada_actual = calcular_jornada_actual(actual);
		Integer dia = JSONUtil.getInteger(actual, "today.day");
		if (dia == null) {
			throw new IOException("Incomplete /api/current payload: missing today.day");
		}
		if (AsistenteBO.getJornadaMod(jornada_actual) == 12 && dia < 5) {
			return -1;
		}
		if (AsistenteBO.getJornadaMod(jornada_actual) == 12 && dia == 5) {
			return 1;
		}
		return 0;
	}

	@SuppressWarnings("unchecked")
	public Integer obtener_jornada_json(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		if (jornada != null) {
			return jornada;
		}

		LinkedHashMap<String, Object> actual = (LinkedHashMap<String, Object>) JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/current");
		int jornada_actual = calcular_jornada_actual(actual);
		AsistenteBO.registrar_jornada_actual_cacheada(Integer.valueOf(jornada_actual));
		setJornada(jornada_actual);

		ajuste_edad = calcular_ajuste_edad(actual);
		incrementar_edad = ajuste_edad > 0;

		return jornada;
	}

	//-----
	// G&S
	//-----
	
	private void setUsuario(Usuario usuario) {
		this.usuario = usuario;
		if (request != null) {
			request.setAttribute("usuario", usuario);
		}
	}
	
	protected Usuario getUsuario() {
		return usuario;
	}
	
	private void setJornada(Integer jornada) {
		this.jornada = jornada;
		if (request != null) {
			request.setAttribute("jornada", jornada);
		}
	}

	private int getJornadaMod(int jornada) {
		return jornada < 976 ? jornada % 16 : (jornada - 976) % AsistenteBO.JORNADAS_TEMPORADA;
	}
	
	protected Integer getJornadaMod(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		return getJornadaMod(obtener_jornada(navegador));
	}
	
	public boolean isIncrementar_edad() {
		return incrementar_edad;
	}

	public int getAjuste_edad() {
		return ajuste_edad;
	}
	
	public void setIncrementar_edad(boolean incrementar_edad) {
		this.incrementar_edad = incrementar_edad;
		this.ajuste_edad = incrementar_edad ? 1 : 0;
	}
}

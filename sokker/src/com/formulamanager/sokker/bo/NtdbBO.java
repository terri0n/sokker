package com.formulamanager.sokker.bo;

import java.io.IOException;
import java.net.URL;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Jugador.DEMARCACION;
import com.formulamanager.sokker.entity.Usuario;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.HttpMethod;
import com.gargoylesoftware.htmlunit.Page;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.WebRequest;
import com.gargoylesoftware.htmlunit.html.HtmlButton;
import com.gargoylesoftware.htmlunit.html.HtmlForm;
import com.gargoylesoftware.htmlunit.html.HtmlInput;
import com.gargoylesoftware.htmlunit.html.HtmlPage;
import com.gargoylesoftware.htmlunit.html.HtmlSelect;
import com.gargoylesoftware.htmlunit.html.HtmlSubmitInput;
import com.gargoylesoftware.htmlunit.javascript.host.event.Event;

/**
 * NOTA: solo he probado las dos webs mayoritarias y la de Francia:
 * - ntdb.sokker.cz
 * - online-manager.co
 * - yfolire.net/~sktables/add-player.php
 */
public class NtdbBO {
	public static int MAX_ID_SELECCION = 800;
	public static int DIF_NT_U21 = 400;
	public static String NOTAS_NTDB = "Direct update from Sokker Asistente";
	
	public static String paises[] = {
			"Polska", // 1
			"New Zealand", // 2
			"England", // 3
			"USA", // 4
			"Canada", // 5
			"Australia", // 6
			"Scotland", // 7
			"Magyarország", // 8
			"România", // 9
			"Italia", // 10
			"Jamaica", // 11
			"Nederland", // 12
			"Česká republika", // 13
			"Slovensko", // 14
			"Deutschland", // 15
			"France", // 16
			"España", // 17
			"México", // 18
			"Argentina", // 19
			"Portugal", // 20
			"Brasil", // 21
			"South Africa", // 22
			"Lietuva", // 23
			"Schweiz", // 24
			"Suomi", // 25
			"Slovenija", // 26
			"Norge", // 27
			"België", // 28
			"Danmark", // 29
			"Österreich", // 30
			"Sverige", // 31
			"Ireland", // 32
			"Eesti", // 33
			"Hrvatska", // 34
			"Uruguay", // 35
			"Colombia", // 36
			"Perú", // 37
			"Nigeria", // 38
			"Srbija", // 39
			"Cymru", // 40
			"Türkiye", // 41
			"Chile", // 42
			"Rossiya", // 43
			"Venezuela", // 44
			"Latvija", // 45
			"Belarus", // 46
			"Bosna i Hercegovina", // 47
			"Misr", // 48
			"Hellas", // 49
			"Ghana", // 50
			"India", // 51
			"Israel", // 52
			"Shqipëria", // 53
			"Bulgaria", // 54
			"Lëtzebuerg", // 55
			"Severna Makedonija", // 56
			"Bolivia", // 57
			"Ecuador", // 58
			"Malaysia", // 59
			"Hong Kong", // 60
			"República Dominicana", // 61
			"Nippon", // 62
			"Ísland", // 63
			"Ukraina", // 64
			"Indonesia", // 65
			"Hayastan", // 66
			"Malta", // 67
			"Honduras", // 68
			"Moldova", // 69
			"Costa Rica", // 70
			"Andorra", // 71
			"Paraguay", // 72
			"Panamá", // 73
			"_unknown", // 74
			"Crna Gora", // 75
			"Kenya", // 76
			"Guatemala", // 77
			"Daehan Minguk", // 78
			"Azərbaycan", // 79
			"Cameroun", // 80
			"Sénégal", // 81
			"Zhōngguó", // 82
			"Singapore", // 83
			"Việt Nam", // 84
			"Kypros", // 85
			"Īrān", // 86
			"Tūnis", // 87
			"as-Saʻūdiyya", // 88
			"Al Maghrib", // 89
			"Prathet Thai", // 90
			"_unknown", // 91
			"El Salvador", // 92
			"_unknown", // 93
			"_unknown", // 94
			"_unknown", // 95
			"Pilipinas", // 96
			"Cuba", // 97
			"_unknown", // 98
			"U.A.E.", // 99
			"Nicaragua", // 100
			"_unknown", // 101
			"_unknown", // 102
			"Kazakhstán", // 103
			"O‘zbekiston", // 104
			"al-Jazā’ir", // 105
			"Sakartvelo", // 106
	};

	/**
	 * Devuelve el nombre del recurso local de la bandera para un ID de país Sokker.
	 * Los IDs de Sokker no son códigos ISO; se mantiene aquí la correspondencia
	 * con los ficheros de WebContent/img/banderas.
	 */
	public static final String[] BANDERAS = {
			"_unknown",
			"PL",
			"NZ",
			"_england",
			"US",
			"CA",
			"AU", // 6
			"_scotland",
			"HU",
			"RO",
			"IT",
			"JM",
			"NL", // 12
			"CZ",
			"SK",
			"DE",
			"FR",
			"ES",
			"MX", // 18
			"AR",
			"PT",
			"BR",
			"ZA",
			"LT",
			"CH", // 24
			"FI",
			"SI",
			"NO",
			"BE",
			"DK",
			"AT", // 30
			"SE",
			"IE",
			"EE",
			"HR",
			"UY",
			"CO", // 36
			"PE",
			"NG",
			"RS",
			"_wales",
			"TR",
			"CL", // 42
			"RU",
			"VE",
			"LV",
			"BY",
			"BA",
			"EG", // 48
			"GR",
			"GH",
			"IN",
			"IL",
			"AL",
			"BG", // 54
			"LU",
			"MK",
			"BO",
			"EC",
			"MY",
			"HK", // 60
			"DO",
			"JP",
			"IS",
			"UA",
			"ID",
			"AM", // 66
			"MT",
			"HN",
			"MD",
			"CR",
			"AD",
			"PY", // 72
			"PA",
			"_unknown",
			"ME",
			"KE",
			"GT",
			"KR", // 78
			"AZ",
			"CM",
			"SN",
			"CN",
			"SG",
			"VN", // 84
			"CY",
			"IR",
			"TN",
			"SA",
			"MA",
			"TH", // 90
			"_unknown",
			"SV",
			"_unknown",
			"_unknown",
			"_unknown",
			"PH", // 96
			"CU",
			"_unknown",
			"AE",
			"NI",
			"_unknown",
			"_unknown", // 102
			"KZ",
			"UZ",
			"DZ",
			"GE"
	};

	public static String getBandera(int idPais) {
		if (idPais < 1 || idPais >= BANDERAS.length || BANDERAS[idPais].isEmpty()) {
			return "_unknown";
		}
		return BANDERAS[idPais];
	}

	public static void actualizar_jugador_remoto(WebClient navegador, Jugador j, URL url, Usuario usuario) throws FailingHttpStatusCodeException, IOException {
		String parametros;
		
		if (url.getHost().contains("ntdb.sokker.cz")) {
			// Con la otra no funciona, me dice BlueZero que use esta
			url = new URL("https://ntdb.sokker.cz/redir.php");
			
			parametros = "teamname=" + j.getEquipo()
			+ (j.getTid() == null || j.getTid().intValue() <= 0 ? "" : "&tid=" + j.getTid())
			+ "&playername=" + j.getNombre()
			+ "&countryid=" + j.getPais()
			+ "&pid=" + j.getPid()
			+ "&age=" + j.getEdad()
			+ "&val=" + j.getValor_original()
			+ "&wag=" + j.getSalario_pais()
			+ "&frm=" + j.getForma()
			+ "&tac=" + j.getDisciplina_tactica()
			+ "&hei=" + j.getAltura()
			+ "&sta=" + j.getCondicion()
			+ "&kee=" + j.getPorteria()
			+ "&pac=" + j.getRapidez()
			+ "&def=" + j.getDefensa()
			+ "&tec=" + j.getTecnica()
			+ "&pla=" + j.getCreacion()
			+ "&pas=" + j.getPases()
			+ "&str=" + j.getAnotacion()
			+ "&langcode=en"
			+ "&obs=Sent by " + usuario.getLogin_sokker() + " through Sokker Asistente"
			;
		} else {
			parametros = "teamname=" + usuario.getEquipo()
				+ (j.getTid() == null || j.getTid().intValue() <= 0 ? "" : "&tid=" + j.getTid())
				+ "&playername=" + j.getNombre()
				+ "&countryid=" + j.getPais()
				+ "&pid=" + j.getPid()
				+ "&age=" + j.getEdad()
				+ "&val=" + j.getValor_original()
		//		+ "&wag=" + j.getSueldo()
				+ "&frm=" + j.getForma()
				+ "&tac=" + j.getDisciplina_tactica()
		//		+ "&hei=" + j.getAltura()
				+ "&sta=" + j.getCondicion()
				+ "&kee=" + j.getPorteria()
				+ "&pac=" + j.getRapidez()
				+ "&def=" + j.getDefensa()
				+ "&tec=" + j.getTecnica()
				+ "&pla=" + j.getCreacion()
				+ "&pas=" + j.getPases()
				+ "&str=" + j.getAnotacion()
		//		+ "&langcode=" + j.getIdioma()
				+ "&obs=Sent by " + usuario.getLogin_sokker() + " through Sokker Asistente"
				;
		}
	
		WebRequest requestSettings = new WebRequest(url, HttpMethod.POST);
		requestSettings.setRequestBody(parametros);
		HtmlPage page = navegador.getPage(requestSettings);
	
		if (j.getPais() == 16) {
			//---------
			// Francia
			//---------
			poner_valor(page, "ID", j.getPid()+"_unknown");
			poner_valor(page, "skillStamina", j.getCondicion()+"_unknown");
			poner_valor(page, "skillKeeper", j.getPorteria()+"_unknown");
			poner_valor(page, "skillPace", j.getRapidez()+"_unknown");
			poner_valor(page, "skillDefending", j.getDefensa()+"_unknown");
			poner_valor(page, "skillTechnique", j.getTecnica()+"_unknown");
			poner_valor(page, "skillPlaymaking", j.getCreacion()+"_unknown");
			poner_valor(page, "skillPassing", j.getPases()+"_unknown");
			poner_valor(page, "skillScoring", j.getAnotacion()+"_unknown");
			//---------
		} else {
			poner_valor(page, "position", j.getDemarcacion_entrenamiento() == null ? "_unknown" : j.getDemarcacion_entrenamiento().name());
		}

		HtmlSubmitInput input = ((HtmlSubmitInput)page.getFirstByXPath("//input[@type='submit']"));
		if (input != null) {
			Page respuesta = input.click();
		} else {
			HtmlButton button = page.getFirstByXPath("//button[@type='submit']");
			
			if (button != null) {
				Page respuesta = button.click();	
			} else {
				// redir.php envía un formulario sin botón de submit (redirige en un onload, pero no parece que haga nada)
				button = (HtmlButton) page.createElement("button");
				button.setAttribute("type", "submit");
				HtmlForm form = page.getForms().get(0);
				form.appendChild(button);
				HtmlPage respuesta = button.click();

				// La página de respuesta es el formulario que vemos en el navegador. ¿Habrá que volver a hacer submit?
				respuesta.getForms().get(0).click();

//				if (j.getPais() == 1) {
//					System.out.println(j.getNombre());
//					System.out.println(respuesta.isHtmlPage() ? ((HtmlPage)respuesta).asXml() : respuesta);
//				}
				
			}

		}

	}
	
	/**
	 * Conservado como shim de compatibilidad para código antiguo. El envío automático
	 * a bases NT/NTDB está deshabilitado y no debe realizar ninguna operación.
	 */
	public static void enviar_jugadores(WebClient navegador, Usuario usuario, List<Jugador> jugadores, int jornada_actual) throws IOException {
		// Envío NTDB deshabilitado.
	}

	/**
	 * Puede venir directamente de SA o bien del formulario de NTDB
	 * @param navegador
	 * @param j
	 * @param jornada_actual
	 * @throws IOException
	 */
	public static void actualizar_jugador_local(Jugador j, int jornada_actual) throws IOException {
		if (j.isActualizado()) {
			j.setNotas(NtdbBO.NOTAS_NTDB);
		} else if (NtdbBO.NOTAS_NTDB.equals(j.getNotas())) {
			// Evitamos que se simule una actualización fiable
			j.setNotas(null);
		}
		
		Integer id_pais = j.getPais() + (j.getEdad() > 21 ? 0 : NtdbBO.DIF_NT_U21);
		
		// Refresco del histórico
		List<Jugador> jugadores_historico = AsistenteBO.leer_jugadores(id_pais, null, true, null/*usuario*/);
		if (jugadores_historico.contains(j)) {
			Jugador historico = jugadores_historico.get(jugadores_historico.indexOf(j));
			j = AsistenteBO.combinar_jugadores(j, historico);
			jugadores_historico.remove(historico);
			jugadores_historico.add(j);

			AsistenteBO.grabar_jugadores_ntdb(jugadores_historico, id_pais, jornada_actual, true);
		} else {
			// Actualizar actual
			List<Jugador> jugadores = AsistenteBO.leer_jugadores(id_pais, null, false, null/*usuario*/);
			if (jugadores.contains(j)) {
				Jugador antiguo = jugadores.get(jugadores.indexOf(j));
				j = AsistenteBO.combinar_jugadores(j, antiguo);
				jugadores.remove(antiguo);
			} else {
				DEMARCACION posicion = j.getDemarcacion_entrenamiento();
				AsistenteBO.asignarGrupoInicial(j, posicion == null ? "OTRA" : posicion.name());
			}
			jugadores.add(j);

			Collections.sort(jugadores, Jugador.getComparator());
			AsistenteBO.grabar_jugadores_ntdb(jugadores, id_pais, jornada_actual, false);
		}
	}
	
	private static void poner_valor(HtmlPage page, String name, String valor) {
		HtmlSelect select = (HtmlSelect)page.getFirstByXPath("//select[@name='" + name + "']");
		if (select != null) {
			select.setSelectedAttribute(valor, true);
		} else {
			HtmlInput input = (HtmlInput)page.getFirstByXPath("//input[@name='" + name + "']");
			if (input != null) {
				input.setValueAttribute(valor);
			}
		}
	}
}

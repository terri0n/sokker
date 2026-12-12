package com.formulamanager.sokker.bo;

import java.io.File;
import java.sql.SQLException;
import java.io.FilenameFilter;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLEncoder;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Properties;
import java.util.Set;

import javax.security.auth.login.LoginException;
import javax.servlet.http.HttpServletRequest;

import org.apache.commons.lang3.StringUtils;

import com.formulamanager.sokker.auxiliares.EmailSenderService;
import com.formulamanager.sokker.auxiliares.FileUtil;
import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.auxiliares.SokkerLegacyXmlParser;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.SystemUtil;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.auxiliares.Zip;
import com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO;
import com.formulamanager.sokker.dao.AsistenteDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Jugador.DEMARCACION;
import com.formulamanager.sokker.entity.Jugador.DEMARCACION_ASISTENTE;
import com.formulamanager.sokker.entity.Jugador.Entrenamiento;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.Pais;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteBackupService;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.AsistenteUpdateDAO;
import com.formulamanager.sokker.persistence.UserDAO;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.StringWebResponse;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.html.DomNode;
import com.gargoylesoftware.htmlunit.html.DomText;
import com.gargoylesoftware.htmlunit.html.HTMLParser;
import com.gargoylesoftware.htmlunit.html.HtmlButton;
import com.gargoylesoftware.htmlunit.html.HtmlInput;
import com.gargoylesoftware.htmlunit.html.HtmlPage;
import com.gargoylesoftware.htmlunit.html.HtmlSubmitInput;
import com.gargoylesoftware.htmlunit.html.HtmlTextArea;
import com.gargoylesoftware.htmlunit.xml.XmlPage;

public class AsistenteBO extends JugadorBO {
	public final static String SOKKER_URL = "https://sokker.org";
//	public final static String PATH_BASE = getPath();
//	public final static String PATH_BACKUP = PATH_BASE + "backup/";
	public final static String ASISTENTE_BACKUP = "asistente_backup.zip";
	public final static String FACTORX_BACKUP = "factorx_backup.zip";
	public final static int ID_ARCADE = 51530;
	public final static int ID_ARCADE_CUP = 51531;
	public final static int ID_CHAMPIONS_CUP = 39933;
	public final static int ID_NT_FRIENDLY = 39934;
	public final static int ID_FRIENDLY = 3;
	public final static int ID_FRIENDLY_CUP = 200;
	public final static int JORNADAS_TEMPORADA = 13;
	public final static int JORNADA_NUEVO_SISTEMA_LIGAS = 976;
	public final static int JORNADA_NUEVO_ENTRENO = 993;
	public final static int PORCENTAJE_AMISTOSOS = 70;
	public final static int PORCENTAJE_OFICIALES = 93;
	public final static float PORCENTAJE_OFICIALES_AVANZADO = 96.5f;
	public final static float LIMITE_ENTRENAMIENTO_RESIDUAL = 18f;
	public final static float LIMITE_ENTRENAMIENTO_FORMACION = 40f;

	public enum TIPO_ENTRENADOR { PRINCIPAL, ASISTENTE, JUVENILES, OTRO }	// Empieza en 1

	private static String getFormSKMail() {
		return "<form action=\"" + AsistenteBO.SOKKER_URL + "/sent.php\" method=\"post\">\r\n" + 
				"	<input type=\"hidden\" name=\"sendmail\" value=\"1\">\r\n" + 
				"	<input type=\"hidden\" name=\"back\" value=\"mailbox\">\r\n" + 
				"	<input type=\"hidden\" name=\"mailtype\" value=\"sokker\" />\r\n" + 
				"	<input type=\"hidden\" name=\"typeto\" value=\"login\">\r\n" + 
				"	<input type=\"text\" name=\"send_to\" />\r\n" + 
				"	<input type=\"text\" name=\"title\" >\r\n" + 
				"	<textarea name=\"text\"></textarea>\r\n" + 
				"	<button type=\"submit\" />" + 
				"</form>";
	}
	
			private static TeamPlayerDAO team_player_dao() throws IOException {
		File database = SqlitePersistence.getAsistenteDatabaseFile();
		if (database == null) throw new IOException("Asistente SQLite no está inicializado");
		return new TeamPlayerDAO(new SqliteDatabase(database, true));
	}

public static List<Jugador> leer_jugadores (Integer tid, String equipo, boolean historico, Usuario usuario) {
		return leer_jugadores(tid, equipo, historico, usuario, null);
	}

	public static List<Jugador> leer_jugadores (Integer tid, String equipo, boolean historico, Usuario usuario, Integer jornada) {
		if (usuario != null) UsuarioBO.refrescar_preferencia_compartir_entrenamiento(usuario);
		List<Jugador> jugadores = new ArrayList<Jugador>();
		String tipo = historico ? "PLAYER_HISTORY" : "PLAYER";
		int snapshotRound = jornada == null ? 0 : jornada;
		try {
			TeamPlayerDAO dao = team_player_dao();
			Map<Integer,Integer> transferRounds = dao.loadTransferRounds(tid);
			Map<Integer,Integer> transferSellerTids = dao.loadTransferSellerTids(tid);
			Map<Integer, String> legacy = dao.load(tid, tipo, snapshotRound);
			Map<Integer, TeamPlayerRecord> relational = dao.loadRelational(tid, tipo, snapshotRound);
			boolean useRelational = !relational.isEmpty()
					&& (legacy.isEmpty() || relational.keySet().equals(legacy.keySet()));
			if (useRelational) {
				for (TeamPlayerRecord record : relational.values()) {
					Usuario formerOwner = record.formerOwnerLogin == null ? null
							: UsuarioBO.leer_usuario(record.formerOwnerLogin, false);
					Jugador jugador = record.toEntity(usuario, formerOwner);
					Integer transferRound = transferRounds.get(Integer.valueOf(record.pid));
					if (transferRound != null) jugador.setJornada_traspaso(transferRound);
					if (equipo != null) jugador.setEquipo(equipo);
					jugadores.add(jugador);
				}
			} else {
				for (Entry<Integer, String> record : legacy.entrySet()) {
					Jugador jugador = new Jugador(record.getKey(), Arrays.asList(record.getValue().split(",", -1)),
							true, null, null, usuario, null, null);
					Integer transferRound = transferRounds.get(record.getKey());
					if (transferRound != null) jugador.setJornada_traspaso(transferRound);
					if (equipo != null) jugador.setEquipo(equipo);
					jugadores.add(jugador);
				}
				// Lazy one-time backfill. Keep the legacy rows authoritative if a
				// malformed or not-yet-supported player cannot be represented safely.
				if (!jugadores.isEmpty()) {
					try {
						dao.backfillRelationalSnapshot(tid, tipo, snapshotRound, crear_registros_relacionales(jugadores));
					} catch (Exception migrationError) {
						try {
							SERVLET_ASISTENTE._log_linea("_EXCEPTIONS",
									"__TID: " + tid + "__ No se pudo completar el backfill relacional de jugadores: "
									+ migrationError + "\n");
						} catch (Exception ignored) { }
					}
				}
			}
			// Seller TID is authoritative even when a former-owner login is stale.
			restaurar_cuentas_vendedoras(jugadores, null, transferSellerTids);
			cargar_historial_compartido_traspasos(jugadores, transferSellerTids);
			return jugadores;
		} catch (SQLException e) {
			throw new IllegalStateException("Error leyendo la plantilla del equipo " + tid, e);
		} catch (IOException e) {
			throw new IllegalStateException("Persistencia SQLite no disponible para el equipo " + tid, e);
		}
	}


    /**
     * Reads one player without hydrating the full roster. Typed rows are
     * authoritative; an old CSV row is used only as a one-time import fallback.
     */
    public static Jugador leer_jugador(Integer tid, String equipo, boolean historico,
            Usuario usuario, Integer pid) throws IOException {
        if (tid == null || pid == null || tid.intValue() <= 0 || pid.intValue() < 0) return null;
        if (usuario != null) UsuarioBO.refrescar_preferencia_compartir_entrenamiento(usuario);
        String tipo = historico ? "PLAYER_HISTORY" : "PLAYER";
        try {
            TeamPlayerDAO dao = team_player_dao();
            TeamPlayerRecord record = dao.loadRelationalPlayer(tid.intValue(), tipo, pid.intValue());
            Jugador jugador;
            if (record != null) {
                Usuario formerOwner = record.formerOwnerLogin == null ? null
                        : UsuarioBO.leer_usuario(record.formerOwnerLogin, false);
                jugador = record.toEntity(usuario, formerOwner);
            } else {
                String legacy = dao.loadPlayer(tid.intValue(), tipo, pid.intValue());
                if (legacy == null) return null;
                jugador = new Jugador(pid, Arrays.asList(legacy.split(",", -1)),
                        true, null, null, usuario, null, null);
                try {
                    Map<Integer, TeamPlayerRecord> one = new LinkedHashMap<Integer, TeamPlayerRecord>();
                    one.put(pid, TeamPlayerRecord.fromEntity(jugador));
                    dao.upsertRelationalPlayer(tid.intValue(), tipo, one.get(pid));
                } catch (Exception migrationError) {
                    try {
                        SERVLET_ASISTENTE._log_linea("_EXCEPTIONS",
                                "__TID: " + tid + "__ No se pudo completar el backfill relacional del PID "
                                        + pid + ": " + migrationError + "\n");
                    } catch (Exception ignored) { }
                }
            }
            Integer transferRound = dao.loadTransferRound(tid.intValue(), pid.intValue());
            if (transferRound != null) jugador.setJornada_traspaso(transferRound);
            if (equipo != null) jugador.setEquipo(equipo);
            Integer sellerTid = dao.loadTransferSellerTid(tid.intValue(), pid.intValue());
            if (sellerTid != null) {
                Map<Integer, Integer> sellerTids = new LinkedHashMap<Integer, Integer>();
                sellerTids.put(pid, sellerTid);
                restaurar_cuentas_vendedoras(Collections.singletonList(jugador), null, sellerTids);
            }
            boolean lookupSuppressed = dao.isTransferLookupSuppressed(tid.intValue(), pid.intValue());
            if (jugador.getJornada_traspaso() != null
                    || (!lookupSuppressed && (sellerTid != null || jugador.getUsuario2() != null
                            || jugador.getUsuario2Login() != null))) {
                // The single-player detail endpoint reports inconsistent
                // provenance instead of silently hiding a malformed legacy link.
                cargar_historial_compartido_traspaso(jugador, sellerTid);
            }
            return jugador;
        } catch (SQLException e) {
            throw new IOException("Error leyendo el jugador " + pid + " del equipo " + tid, e);
        }
    }

    /**
     * Main-table read: current player data plus at most one previous snapshot
     * for the comparison indicators. Older training history is loaded only
     * by the per-player expansion endpoint.
     */
    public static List<Jugador> leer_jugadores_resumen(Integer tid, String equipo, boolean historico, Usuario usuario) {
        if (usuario != null) UsuarioBO.refrescar_preferencia_compartir_entrenamiento(usuario);
        List<Jugador> jugadores = new ArrayList<Jugador>();
        String tipo = historico ? "PLAYER_HISTORY" : "PLAYER";
        try {
            TeamPlayerDAO dao = team_player_dao();
            Map<Integer,Integer> transferRounds = dao.loadTransferRounds(tid);
            Map<Integer,Integer> transferSellerTids = dao.loadTransferSellerTids(tid);
            Map<Integer, String> legacy = dao.loadSummary(tid, tipo, 0);
            Map<Integer, TeamPlayerRecord> relational = dao.loadRelational(tid, tipo);
            boolean useRelational = !relational.isEmpty()
                    && (legacy.isEmpty() || relational.keySet().equals(legacy.keySet()));
            if (useRelational) {
                for (TeamPlayerRecord record : relational.values()) {
                    Usuario formerOwner = record.formerOwnerLogin == null ? null
                            : UsuarioBO.leer_usuario(record.formerOwnerLogin, false);
                    Jugador jugador = record.toSummaryEntity(usuario, formerOwner);
                    Integer transferRound = transferRounds.get(Integer.valueOf(record.pid));
                    if (transferRound != null) jugador.setJornada_traspaso(transferRound);
                    if (equipo != null) jugador.setEquipo(equipo);
                    jugadores.add(jugador);
                }
            } else {
                for (Entry<Integer, String> record : legacy.entrySet()) {
                    Jugador jugador = new Jugador(record.getKey(), Arrays.asList(record.getValue().split(",", -1)),
                            true, null, null, usuario, null, null, 1);
                    Integer transferRound = transferRounds.get(record.getKey());
                    if (transferRound != null) jugador.setJornada_traspaso(transferRound);
                    if (equipo != null) jugador.setEquipo(equipo);
                    jugadores.add(jugador);
                }
            }
            restaurar_cuentas_vendedoras(jugadores, null, transferSellerTids);
            return jugadores;
        } catch (SQLException e) {
            throw new IllegalStateException("Error leyendo el resumen de jugadores del equipo " + tid, e);
        } catch (IOException e) {
            throw new IllegalStateException("Persistencia SQLite no disponible para el equipo " + tid, e);
        }
    }

    /**
     * Loads former-club snapshots only for the read-only player history view.
     * The source records remain stored under the seller's TID and are never
     * copied into the destination roster.
     */
    private static void cargar_historial_compartido_traspaso(Jugador jugador, Integer sellerTidPersistido)
            throws IOException {
        Map<Integer, Integer> jornadasEntradaVisitadas = new HashMap<Integer, Integer>();
        if (jugador != null && jugador.getUsuario() != null && jugador.getUsuario().getTid() != null
                && jugador.getJornada_traspaso() != null) {
            jornadasEntradaVisitadas.put(jugador.getUsuario().getTid(), jugador.getJornada_traspaso());
        }
        cargar_historial_compartido_traspaso(jugador, sellerTidPersistido, jornadasEntradaVisitadas);
    }

    /**
     * Loads the previous account's own history recursively. Each transfer edge
     * is independently gated by the bilateral sharing preferences of its two
     * clubs. The returned flag indicates whether history older than this
     * account's entry boundary was actually authorized and linked.
     */
    private static boolean cargar_historial_compartido_traspaso(Jugador jugador, Integer sellerTidPersistido,
            Map<Integer, Integer> jornadasEntradaVisitadas) throws IOException {
        if (jugador == null || jugador.getPid() == null || jugador.getPid().intValue() <= 0) return false;
        if (jugador.getJornada_traspaso() == null) {
            if (sellerTidPersistido != null || jugador.getUsuario2() != null || jugador.getUsuario2Login() != null) {
                throw new IOException("El jugador " + jugador.getPid()
                        + " tiene un club anterior asociado pero carece de jornada de traspaso");
            }
            return false;
        }

        Usuario destino = jugador.getUsuario();
        Usuario vendedor = jugador.getUsuario2();
        if (destino == null) return false;
        if (vendedor == null && sellerTidPersistido == null && jugador.getUsuario2Login() != null) {
            try {
                vendedor = UsuarioBO.leer_usuario(jugador.getUsuario2Login(), false);
                if (vendedor != null && vendedor.getUsuario_principal() != null) vendedor = null;
                jugador.setUsuario2(vendedor);
            } catch (RuntimeException e) {
                throw new IOException("No se pudo resolver el antiguo propietario del jugador " + jugador.getPid(), e);
            }
        }

        int jornadaTraspaso = jugador.getJornada_traspaso().intValue();
        Integer sellerTid = sellerTidPersistido != null ? sellerTidPersistido
                : (vendedor == null ? null : vendedor.getTid());
        if (sellerTidPersistido != null) {
            if (sellerTidPersistido.intValue() <= 0) {
                throw new IOException("TID vendedor persistido inválido para el jugador " + jugador.getPid());
            }
            if (vendedor == null || !sellerTidPersistido.equals(vendedor.getTid())) {
                // Never evaluate sharing consent against a stale serialized
                // account. The database edge identifies the actual seller.
                vendedor = resolver_cuenta_por_tid(sellerTidPersistido);
                jugador.setUsuario2(vendedor);
            }
        }
        // Both sides may revoke consent while an HTTP session remains open.
        // Refresh both persisted preferences before exposing former-club weeks.
        if (!UsuarioBO.refrescar_preferencia_compartir_entrenamiento(destino)
                || !destino.isCompartir_entrenamiento_traspasados()
                || vendedor == null
                || !UsuarioBO.refrescar_preferencia_compartir_entrenamiento(vendedor)
                || !vendedor.isCompartir_entrenamiento_traspasados()) {
            enlazar_historial_traspaso(jugador, null, jornadaTraspaso, null);
            return false;
        }

        if (sellerTid == null || sellerTid.intValue() <= 0) {
            throw new IOException("La cuenta del club anterior no tiene un TID válido para el jugador " + jugador.getPid());
        }
        TeamPlayerDAO dao = team_player_dao();
        TeamPlayerDAO.FormerClubPlayerRecord sellerRecord;
        try {
            // Select the seller tenure that existed before this transfer. A club
            // may legitimately appear again earlier in the player's career.
            sellerRecord = dao.loadFormerClubPlayerRecord(sellerTid.intValue(),
                    jugador.getPid().intValue(), Integer.valueOf(jornadaTraspaso));
        } catch (SQLException e) {
            throw new IOException("Error leyendo el histórico del jugador " + jugador.getPid()
                    + " en el club anterior " + sellerTid, e);
        }
        String historico = sellerRecord == null ? null : sellerRecord.getHistorical();
        String actual = sellerRecord == null ? null : sellerRecord.getCurrent();
        TeamPlayerRecord historicoRelacional = sellerRecord == null ? null : sellerRecord.getHistoricalRecord();
        TeamPlayerRecord actualRelacional = sellerRecord == null ? null : sellerRecord.getCurrentRecord();
        Integer jornadaEntradaVendedor = sellerRecord == null ? null : sellerRecord.getTransferRound();
        Integer tidAnteriorVendedor = sellerRecord == null ? null : sellerRecord.getSellerTid();
        Integer siguienteEntradaVendedor = sellerRecord == null ? null : sellerRecord.getNextTransferRound();
        registrar_etapa_visitada(jornadasEntradaVisitadas, sellerTid, jornadaEntradaVendedor,
                siguienteEntradaVendedor, jugador.getPid().intValue());
        boolean tieneHistoricoVendedor = historico != null || historicoRelacional != null;
        boolean tieneActualVendedor = actual != null || actualRelacional != null;
        if (tieneHistoricoVendedor && tieneActualVendedor) {
            throw new IOException("El jugador " + jugador.getPid()
                    + " aparece simultáneamente en la plantilla y en el histórico del club anterior " + sellerTid);
        }
        TeamPlayerRecord registroVendedor = historicoRelacional != null
                ? historicoRelacional : actualRelacional;
        String serialized = historico != null ? historico : actual;
        if (registroVendedor == null && serialized == null) {
            // This club has no training record for the player, so it is not a
            // training tenure in the history chain. Keep older snapshots from
            // a previous stay at the current club and let the caller include
            // them directly; this is different from a consent-denied edge.
            enlazar_historial_traspaso(jugador, null, jornadaTraspaso, null);
            return true;
        }

        Jugador origen;
        try {
            origen = registroVendedor != null
                    ? registroVendedor.toEntity(vendedor, null)
                    : new Jugador(jugador.getPid(),
                            Arrays.asList(serialized.split(",", -1)), true, null, null, vendedor, null, null);
        } catch (RuntimeException e) {
            throw new IOException("Histórico inválido del jugador " + jugador.getPid()
                    + " en el club anterior " + sellerTid, e);
        }
        // A club may have several tenures, but its account stores one merged
        // serialized chain. When no incoming episode exists before this
        // transfer, retain only snapshots preceding the next return to the
        // same club; otherwise later-tenure snapshots would leak backwards.
        if (siguienteEntradaVendedor != null) {
            origen = recortar_historial_antes_de(origen, siguienteEntradaVendedor.intValue(),
                    jugador.getPid().intValue(), sellerTid.intValue());
        }
        if (jornadaEntradaVendedor != null) {
            origen.setJornada_traspaso(jornadaEntradaVendedor);
        } else {
            // No incoming provenance means this is the player's first tenure
            // in this club, not the seller of a later return.
            origen.setJornada_traspaso(null);
            origen.setUsuario2(null);
        }

        // For a selected episode, database provenance is authoritative.
        Integer tidAnterior;
        if (jornadaEntradaVendedor != null) {
            tidAnterior = tidAnteriorVendedor;
            if (tidAnterior == null) {
                origen.setUsuario2(null);
            } else if (origen.getUsuario2() == null
                    || !tidAnterior.equals(origen.getUsuario2().getTid())) {
                origen.setUsuario2(resolver_cuenta_por_tid(tidAnterior));
            }
        } else {
            tidAnterior = null;
        }

        boolean tienePropietarioAnterior = tidAnterior != null || origen.getUsuario2() != null;
        if (tienePropietarioAnterior && jornadaEntradaVendedor == null) {
            throw new IOException("Falta la jornada de entrada del jugador " + jugador.getPid()
                    + " en el club anterior " + sellerTid + "; no se puede delimitar su histórico por propietario");
        }

        boolean historialAnteriorCompartido = false;
        if (tienePropietarioAnterior && origen.getUsuario2() != null) {
            historialAnteriorCompartido = cargar_historial_compartido_traspaso(origen, tidAnterior, jornadasEntradaVisitadas);
        } else if (jornadaEntradaVendedor != null) {
            // The former owner's account is not available in Sokker Asistente;
            // keep only the weeks that belong to the immediate seller.
            enlazar_historial_traspaso(origen, null, jornadaEntradaVendedor.intValue(), null);
        }

        return enlazar_historial_traspaso(jugador, origen, jornadaTraspaso, jornadaEntradaVendedor,
                tienePropietarioAnterior, historialAnteriorCompartido);
    }

    /**
     * Selects the first snapshot of a tenure before its next recorded return
     * boundary. The source chain is descending and is never modified.
     */
    static Jugador recortar_historial_antes_de(Jugador raiz, int limiteSuperior, int pid, int tid)
            throws IOException {
        if (raiz == null || limiteSuperior <= 0) {
            throw new IllegalArgumentException("A player and a valid upper transfer boundary are required");
        }
        int jornadaAnterior = Integer.MAX_VALUE;
        Jugador cursor = raiz;
        while (cursor != null) {
            if (cursor.getJornada() == null || cursor.getJornada().intValue() >= jornadaAnterior) {
                throw new IOException("Histórico desordenado al separar etapas del jugador " + pid
                        + " en el club " + tid);
            }
            jornadaAnterior = cursor.getJornada().intValue();
            if (jornadaAnterior < limiteSuperior) return cursor;
            cursor = cursor.getOriginal();
        }
        throw new IOException("No hay snapshots del jugador " + pid + " en el club " + tid
                + " anteriores a la jornada de retorno " + limiteSuperior);
    }

    /**
     * A repeated TID is valid only when the selected tenure is strictly older.
     * A null incoming round denotes the first tenure; its next-entry boundary
     * proves that it predates the already visited return to this club.
     */
    static void registrar_etapa_visitada(Map<Integer, Integer> jornadasEntradaVisitadas,
            Integer tid, Integer jornadaEntrada, int pid) throws IOException {
        registrar_etapa_visitada(jornadasEntradaVisitadas, tid, jornadaEntrada, null, pid);
    }

    static void registrar_etapa_visitada(Map<Integer, Integer> jornadasEntradaVisitadas,
            Integer tid, Integer jornadaEntrada, Integer siguienteEntrada, int pid) throws IOException {
        if (jornadasEntradaVisitadas == null || tid == null || tid.intValue() <= 0) {
            throw new IllegalArgumentException("Visit history and a valid club TID are required");
        }
        Integer jornadaAnterior = jornadasEntradaVisitadas.get(tid);
        if (jornadaAnterior != null) {
            boolean etapaAnterior;
            if (jornadaEntrada != null) {
                etapaAnterior = jornadaEntrada.intValue() < jornadaAnterior.intValue();
            } else {
                etapaAnterior = jornadaAnterior.intValue() > 0 && siguienteEntrada != null
                        && siguienteEntrada.intValue() <= jornadaAnterior.intValue();
            }
            if (!etapaAnterior) {
                throw new IOException("La cadena de traspasos no retrocede cronológicamente para el jugador "
                        + pid + " al volver al club " + tid);
            }
        }
        jornadasEntradaVisitadas.put(tid, jornadaEntrada == null ? Integer.valueOf(0) : jornadaEntrada);
    }

    private static Usuario resolver_cuenta_por_tid(Integer tid) throws IOException {
        if (tid == null || tid.intValue() <= 0) throw new IllegalArgumentException("TID vendedor inválido");
        return resolver_cuentas_por_tid(Collections.singleton(tid)).get(tid);
    }

    /**
     * Resolves several former clubs from one account scan. Missing accounts are
     * intentionally absent from the result; their stable TIDs remain persisted
     * independently and can be resolved if the account is added later.
     */
    private static Map<Integer, Usuario> resolver_cuentas_por_tid(Set<Integer> tids) throws IOException {
        Map<Integer, Usuario> resultado = new HashMap<Integer, Usuario>();
        if (tids == null || tids.isEmpty()) return resultado;
        try {
            for (Usuario candidato : UsuarioBO.leer_usuarios()) {
                if (candidato.getUsuario_principal() != null || candidato.getTid() == null
                        || !tids.contains(candidato.getTid())) continue;
                Integer tid = candidato.getTid();
                if (resultado.containsKey(tid)) {
                    throw new IOException("Hay varias cuentas de Sokker Asistente para el club vendedor " + tid);
                }
                resultado.put(tid, candidato);
            }
            return resultado;
        } catch (IllegalStateException e) {
            throw new IOException("No se pudieron resolver las cuentas de los clubes vendedores " + tids, e);
        }
    }

    /**
     * Rehydrates seller account references from stable TIDs after loading player
     * snapshots from SQLite. The persisted TID is authoritative; a serialized
     * reference is retained only when it identifies that same Sokker team.
     */
    static void restaurar_cuentas_vendedoras(List<Jugador> actuales, List<Jugador> historicos,
            Map<Integer, Integer> sellerTids) throws IOException {
        if (sellerTids == null || sellerTids.isEmpty()) return;
        Set<Integer> necesarios = new HashSet<Integer>();
        recoger_tids_vendedores(actuales, sellerTids, necesarios);
        recoger_tids_vendedores(historicos, sellerTids, necesarios);
        Map<Integer, Usuario> cuentas = resolver_cuentas_por_tid(necesarios);
        restaurar_cuentas_vendedoras(actuales, sellerTids, cuentas);
        restaurar_cuentas_vendedoras(historicos, sellerTids, cuentas);
    }

    private static void recoger_tids_vendedores(List<Jugador> jugadores, Map<Integer, Integer> sellerTids,
            Set<Integer> necesarios) {
        if (jugadores == null) return;
        for (Jugador jugador : jugadores) {
            if (jugador == null) continue;
            Integer tidPersistido = sellerTids.get(jugador.getPid());
            Usuario referencia = jugador.getUsuario2();
            if (tidPersistido != null && (referencia == null || !tidPersistido.equals(referencia.getTid()))) {
                necesarios.add(tidPersistido);
            }
        }
    }

    /**
     * Adds authorized former-club snapshots to a read-only player chain.
     * A bad or unavailable seller history must not make the current roster
     * unreadable; it is logged and retried on the next full read.
     */
    private static void cargar_historial_compartido_traspasos(List<Jugador> jugadores,
            Map<Integer, Integer> sellerTids) {
        if (jugadores == null) return;
        for (Jugador jugador : jugadores) {
            if (jugador == null || jugador.getJornada_traspaso() == null) continue;
            Integer sellerTid = sellerTids == null ? null : sellerTids.get(jugador.getPid());
            cargar_historial_compartido_traspaso_seguro(jugador, sellerTid);
        }
    }

    private static void cargar_historial_compartido_traspaso_seguro(Jugador jugador, Integer sellerTid) {
        if (jugador == null) return;
        try {
            cargar_historial_compartido_traspaso(jugador, sellerTid);
        } catch (IOException | RuntimeException e) {
            Integer tid = jugador.getUsuario() == null ? null : jugador.getUsuario().getTid();
            try {
                SERVLET_ASISTENTE._log_linea("_EXCEPTIONS",
                        "__TID: " + tid + "__PID: " + jugador.getPid()
                                + "__ No se pudo reconstruir el historial compartido del club anterior: " + e + "\n");
            } catch (IOException | RuntimeException ignored) { }
        }
    }

    private static void restaurar_cuentas_vendedoras(List<Jugador> jugadores, Map<Integer, Integer> sellerTids,
            Map<Integer, Usuario> cuentas) {
        if (jugadores == null) return;
        for (Jugador jugador : jugadores) {
            if (jugador == null) continue;
            Integer tidPersistido = sellerTids.get(jugador.getPid());
            if (tidPersistido == null) continue;
            Usuario referencia = jugador.getUsuario2();
            if (referencia != null && tidPersistido.equals(referencia.getTid())) continue;
            // If the configured account is unavailable, clear a stale reference
            // rather than checking consent against a different club.
            jugador.setUsuario2(cuentas.get(tidPersistido));
        }
    }

    /**
     * Builds an in-memory, read-only history chain. When seller-owned snapshots
     * exist, they replace the destination's older chain and are limited to the
     * seller's own tenure. With no seller week to insert, the destination's
     * existing chain is retained because it may contain an earlier stay at the
     * same club. The transfer week itself belongs to the buyer.
     */
    public static void enlazar_historial_traspaso(Jugador destino, Jugador origen,
            int jornadaTraspaso, Integer jornadaEntradaVendedor) throws IOException {
        enlazar_historial_traspaso(destino, origen, jornadaTraspaso, jornadaEntradaVendedor,
                origen != null && origen.getUsuario2() != null, false);
    }

    public static void enlazar_historial_traspaso(Jugador destino, Jugador origen,
            int jornadaTraspaso, Integer jornadaEntradaVendedor, boolean vendedorTienePropietarioAnterior)
            throws IOException {
        enlazar_historial_traspaso(destino, origen, jornadaTraspaso, jornadaEntradaVendedor,
                vendedorTienePropietarioAnterior, false);
    }

    private static boolean enlazar_historial_traspaso(Jugador destino, Jugador origen,
            int jornadaTraspaso, Integer jornadaEntradaVendedor, boolean vendedorTienePropietarioAnterior,
            boolean incluirHistorialAnteriorAutorizado) throws IOException {
        if (destino == null || jornadaTraspaso <= 0) {
            throw new IllegalArgumentException("Jugador destino y jornada de traspaso válidos son obligatorios");
        }
        if (destino.getJornada() == null) {
            throw new IOException("El jugador destino no tiene jornada para delimitar su histórico: PID " + destino.getPid());
        }
        if (jornadaEntradaVendedor != null && jornadaEntradaVendedor.intValue() <= 0) {
            throw new IOException("Jornada de entrada inválida en el club anterior para el jugador " + destino.getPid());
        }
        if (origen != null && vendedorTienePropietarioAnterior && jornadaEntradaVendedor == null) {
            throw new IOException("Falta la jornada de entrada del jugador " + destino.getPid()
                    + " en el club anterior; no se puede delimitar su histórico por propietario");
        }

        // Validate and calculate both cuts before mutating either chain.
        int jornadaRaizDestino = destino.getJornada().intValue();
        int limiteHistorialVendedor = Math.min(jornadaTraspaso, jornadaRaizDestino);
        Jugador colaDestino = destino;
        Jugador corteDestino = null;
        int jornadaAnteriorDestino = jornadaRaizDestino;
        while (colaDestino.getOriginal() != null) {
            Jugador anterior = colaDestino.getOriginal();
            if (anterior.getJornada() == null || anterior.getJornada().intValue() >= jornadaAnteriorDestino) {
                throw new IOException("Histórico destino desordenado para el jugador " + destino.getPid());
            }
            if (anterior.getJornada().intValue() < jornadaTraspaso) {
                corteDestino = colaDestino;
                break;
            }
            colaDestino = anterior;
            jornadaAnteriorDestino = anterior.getJornada().intValue();
        }

        Jugador primeraJornadaVendedor = null;
        Jugador ultimaJornadaVendedor = null;
        if (origen != null) {
            int jornadaAnteriorOrigen = Integer.MAX_VALUE;
            Jugador cursor = origen;
            while (cursor != null) {
                if (cursor.getJornada() == null || cursor.getJornada().intValue() >= jornadaAnteriorOrigen) {
                    throw new IOException("Histórico del club anterior desordenado para el jugador " + destino.getPid());
                }
                int ronda = cursor.getJornada().intValue();
                jornadaAnteriorOrigen = ronda;

                if (ronda < limiteHistorialVendedor) {
                    if (!incluirHistorialAnteriorAutorizado && jornadaEntradaVendedor != null
                            && ronda < jornadaEntradaVendedor.intValue()) {
                        break;
                    }
                    if (primeraJornadaVendedor == null) primeraJornadaVendedor = cursor;
                    ultimaJornadaVendedor = cursor;
                }
                cursor = cursor.getOriginal();
            }
        }

        if (primeraJornadaVendedor != null) {
            // Only replace the destination's older chain when there are actual
            // seller-owned snapshots to insert. If the former club has no
            // training record (or no authorized week), older destination
            // snapshots may belong to a previous stay at this same club.
            if (corteDestino != null) corteDestino.setOriginal(null);

            // Transfer metadata was applied before recursively attaching the
            // previous owner's chain. Do not propagate it now: that chain has
            // its own independent owner boundary.
            if (!incluirHistorialAnteriorAutorizado && ultimaJornadaVendedor.getOriginal() != null) {
                ultimaJornadaVendedor.setOriginal(null);
            }
            colaDestino.setOriginalCompartido(primeraJornadaVendedor);
            return true;
        }
        return false;
    }

public static boolean existe_jugador(Integer pid, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		XmlPage pagina = navegador.getPage(AsistenteBO.SOKKER_URL + "/xml/player-" + pid + ".xml");
	
		DomNode domNodeN = pagina.getFirstByXPath("player/name/text()");
		DomNode domNodeT = pagina.getFirstByXPath("player/teamID/text()");
		if (domNodeN == null || Integer.valueOf(domNodeT.asText()) == 0) {
			return false;
		} else {
			return true;
		}
	}
	
	// Obtiene los valores p�blicos de un jugador
/*	public static Jugador obtener_jugador(Integer pid, boolean nt, int jornada_actual, Usuario usuario, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException  {
		XmlPage pagina = navegador.getPage(AsistenteBO.SOKKER_URL + "/xml/player-" + pid + ".xml");
	
		DomNode domNodeN = pagina.getFirstByXPath("player/name/text()");
		if (domNodeN == null) {
			return null;
		}
		
		String nombre = ((DomText) domNodeN).asText();
		DomNode domNodeA = pagina.getFirstByXPath("player/surname/text()");
		String apellido = domNodeA == null ? null : ((DomText) domNodeA).asText();
		Integer edad = new Integer(((DomText) pagina.getFirstByXPath("player/age/text()")).asText());
		Integer valor = new Integer(((DomText) pagina.getFirstByXPath("player/value/text()")).asText()) / 4;
		Integer tid = new Integer(((DomText) pagina.getFirstByXPath("player/teamID/text()")).asText());

		Jugador j = new Jugador(pid, nombre + " " + apellido, edad, valor, tid, usuario);

		j.setJornada(jornada_actual);
		j.setForma(new Integer(((DomText) pagina.getFirstByXPath("player/skillForm/text()")).asText()));
		j.setPais(new Integer(((DomText) pagina.getFirstByXPath("player/countryID/text()")).asText()));
		j.setFecha(new Date());
		j.setTarjetas(new Integer(((DomText) pagina.getFirstByXPath(nt ? "player/ntCards/text()" : "player/cards/text()")).asText()));
		j.setNt(new Integer(((DomText) pagina.getFirstByXPath("player/national/text()")).asText()));
		j.setLesion(new Integer(((DomText) pagina.getFirstByXPath("player/injuryDays/text()")).asText()));
		j.setEn_venta(new Integer(((DomText) pagina.getFirstByXPath("player/transferList/text()")).asText()));

		j.setDisciplina_tactica(new Integer(((DomText) pagina.getFirstByXPath("player/skillDiscipline/text()")).asText()));
		j.setSalario(new Integer(((DomText) pagina.getFirstByXPath("player/wage/text()")).asText()));
		j.setExperiencia(new Integer(((DomText) pagina.getFirstByXPath("player/skillExperience/text()")).asText()));
		j.setTrabajo_en_equipo(new Integer(((DomText) pagina.getFirstByXPath("player/skillTeamwork/text()")).asText()));
		j.setAltura(new Integer(((DomText) pagina.getFirstByXPath("player/height/text()")).asText()));
		j.setPeso(new Integer(((DomText) pagina.getFirstByXPath("player/weight/text()")).asText().replace(".", "")));
		j.setIMC(new Integer(((DomText) pagina.getFirstByXPath("player/BMI/text()")).asText().replace(".", "")));

		if (nt && j.getEn_venta() > 0) {
			try {
				new Navegador(false, null) {
					@Override
					protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
						actualizar_jugador(navegador, j, true);
						j.setActualizado(true); // Actualizado autom�ticamente
					}
				};
			} catch (Exception e) {
				e.printStackTrace();
				
				StringWriter sw = new StringWriter();
				e.printStackTrace(new PrintWriter(sw));
				SERVLET_ASISTENTE._log_linea("_EXCEPTIONS", "__TID: " + tid + "__PID: " + j.getPid() + sw.toString() + "\n");
			}
		}

		return j;
	}
	
	public static List<Jugador> obtener_jugadores(Integer tid, int jornada_actual, Usuario usuario, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
		ArrayList<Jugador> lista = new ArrayList<Jugador>();

		XmlPage pagina = navegador.getPage(AsistenteBO.SOKKER_URL + "/xml/players-" + tid + ".xml");
SERVLET_ASISTENTE._log_linea("_XMLS", "__TID: " + tid + "__\n" + pagina.asXml());
		ArrayList<DomNode> jugadores = (ArrayList<DomNode>) pagina.getByXPath("//player");
		for (DomNode jugador : jugadores) {
			Integer id = new Integer(((DomText) jugador.getFirstByXPath("ID/text()")).asText());
			DomNode domNodeN = jugador.getFirstByXPath("name/text()");
			String nombre = domNodeN == null ? null : ((DomText) domNodeN).asText();
			DomNode domNodeA = jugador.getFirstByXPath("surname/text()");
			String apellido = domNodeA == null ? null : ((DomText) domNodeA).asText();
			Integer edad = new Integer(((DomText) jugador.getFirstByXPath("age/text()")).asText());
			Integer valor = new Integer(((DomText) jugador.getFirstByXPath("value/text()")).asText()) / 4;
			Integer tid_duenyo = new Integer(((DomText) jugador.getFirstByXPath("teamID/text()")).asText());

			Jugador j = new Jugador(id, nombre + " " + apellido, edad, valor, tid_duenyo, usuario);

			j.setJornada(jornada_actual);
			j.setForma(new Integer(((DomText) jugador.getFirstByXPath("skillForm/text()")).asText()));
			j.setPais(new Integer(((DomText) jugador.getFirstByXPath("countryID/text()")).asText()));
			j.setFecha(new Date());
			j.setTarjetas(new Integer(((DomText) jugador.getFirstByXPath(tid < NtdbBO.MAX_ID_SELECCION ? "ntCards/text()" : "cards/text()")).asText()));
			j.setNt(new Integer(((DomText) jugador.getFirstByXPath("national/text()")).asText()));
			j.setLesion(new Integer(((DomText) jugador.getFirstByXPath("injuryDays/text()")).asText()));
			j.setEn_venta(new Integer(((DomText) jugador.getFirstByXPath("transferList/text()")).asText()));
			
			// NTDB
			j.setDisciplina_tactica(new Integer(((DomText) jugador.getFirstByXPath("skillDiscipline/text()")).asText()));
			// Ahora ya no har�a falta multiplicar por 4 porque al mostrar al jugador multiplico por la moneda del pa�s del usuario. Pero, por compatibilizarlo con lo que ten�a, lo guardo en euros 
			j.setValor_original(valor * 4);

			j.setSalario(new Integer(((DomText) jugador.getFirstByXPath("wage/text()")).asText()));
			j.setExperiencia(new Integer(((DomText) jugador.getFirstByXPath("skillExperience/text()")).asText()));
			j.setTrabajo_en_equipo(new Integer(((DomText) jugador.getFirstByXPath("skillTeamwork/text()")).asText()));
			j.setAltura(new Integer(((DomText) jugador.getFirstByXPath("height/text()")).asText()));
			j.setPeso(new Integer(((DomText) jugador.getFirstByXPath("weight/text()")).asText().replace(".",  "")));
			j.setIMC(new Integer(((DomText) jugador.getFirstByXPath("BMI/text()")).asText().replace(".", "")));

			DomText dem = jugador.getFirstByXPath("trainingPosition/text()");
			j.setDemarcacion_entrenamiento(dem == null ? null : DEMARCACION.values()[Integer.valueOf(dem.asText())]);
			
			if (j.getEn_venta() > 0 && tid < NtdbBO.MAX_ID_SELECCION) {
				try {
					new Navegador(false, null) {
						@Override
						protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
							actualizar_jugador(navegador, j, true);
							j.setActualizado(true); // Actualizado autom�ticamente
						}
					};
				} catch (Exception e) {
					e.printStackTrace();
					SERVLET_ASISTENTE._log_linea("_EXCEPTIONS", "__TID: " + tid + "__PID: " + j.getPid() + "\n");
				}
			} else {
				try {
					j.setCondicion(new Integer(((DomText) jugador.getFirstByXPath("skillStamina/text()")).asText()));
					j.setRapidez(new Integer(((DomText) jugador.getFirstByXPath("skillPace/text()")).asText()));
					j.setTecnica(new Integer(((DomText) jugador.getFirstByXPath("skillTechnique/text()")).asText()));
					j.setPases(new Integer(((DomText) jugador.getFirstByXPath("skillPassing/text()")).asText()));
					j.setPorteria(new Integer(((DomText) jugador.getFirstByXPath("skillKeeper/text()")).asText()));
					j.setDefensa(new Integer(((DomText) jugador.getFirstByXPath("skillDefending/text()")).asText()));
					j.setCreacion(new Integer(((DomText) jugador.getFirstByXPath("skillPlaymaking/text()")).asText()));
					j.setAnotacion(new Integer(((DomText) jugador.getFirstByXPath("skillScoring/text()")).asText()));

					j.setEntrenamiento_avanzado(new Boolean(((DomText) jugador.getFirstByXPath("isInTrainingSlot/text()")).asText().replace(".", "")));
					j.setActualizado(true); // Actualizado autom�ticamente
				} catch (Exception e) {
					// En las NTs no tendremos las habilidades
				}
			}
			
			lista.add(j);
		}

		return lista;
	}*/
	
	private static Map<Integer, TeamPlayerRecord> crear_registros_relacionales(List<? extends Jugador> jugadores) {
		Map<Integer, TeamPlayerRecord> records = new LinkedHashMap<Integer, TeamPlayerRecord>();
		for (Jugador jugador : jugadores) {
			if (jugador == null || jugador.getPid() == null)
				throw new IllegalArgumentException("Jugador sin PID en la persistencia relacional");
			records.put(jugador.getPid(), TeamPlayerRecord.fromEntity(jugador));
		}
		return records;
	}


    /**
     * Backfills a legacy dataset before the first typed-only update. Once
     * typed rows exist without a legacy payload they are already authoritative.
     */
    private static Map<Integer, TeamPlayerRecord> completar_registros_relacionales(
            int tid, String recordType, Map<Integer, String> legacy,
            Map<Integer, TeamPlayerRecord> typed, Usuario usuario, String equipo)
            throws SQLException, IOException {
        if (legacy == null || typed == null) throw new IllegalArgumentException("Player datasets are required");
        if (legacy.isEmpty() || typed.keySet().equals(legacy.keySet())) return typed;
        return convertir_registros_relacionales(tid, recordType, legacy, usuario, equipo);
    }

    private static Map<Integer, TeamPlayerRecord> convertir_registros_relacionales(
            int tid, String recordType, Map<Integer, String> legacy, Usuario usuario, String equipo)
            throws SQLException, IOException {
        if (legacy == null) throw new IllegalArgumentException("Legacy player dataset is required");
        boolean junior = "JUVENILE".equals(recordType) || "JUVENILE_HISTORY".equals(recordType);
        try {
            List<Jugador> entities = new ArrayList<Jugador>();
            for (Entry<Integer, String> entry : legacy.entrySet()) {
                Jugador entity;
                if (junior) {
                    entity = new Juvenil(entry.getKey(),
                            Arrays.asList(entry.getValue().split(",", -1)), true, null, usuario);
                } else {
                    entity = new Jugador(entry.getKey(),
                            Arrays.asList(entry.getValue().split(",", -1)), true, null, null,
                            usuario, null, null);
                }
                entity.setTid(Integer.valueOf(tid));
                if (equipo != null) entity.setEquipo(equipo);
                entities.add(entity);
            }
            Map<Integer, TeamPlayerRecord> converted = crear_registros_relacionales(entities);
            if (!converted.keySet().equals(legacy.keySet())) {
                throw new SQLException("Relational conversion verification failed for tid " + tid
                        + " and record type " + recordType);
            }
            return converted;
        } catch (RuntimeException e) {
            throw new SQLException("Cannot convert legacy team data for tid " + tid
                    + " and record type " + recordType, e);
        }
    }

    /**
     * Converts every imported current and numbered player/junior document.
     * Legacy payloads are retained as recovery sources; typed rows are read
     * back and compared before a document is considered migrated.
     */
    public static int migrar_registros_relacionales() throws IOException, SQLException {
        File database = SqlitePersistence.getAsistenteDatabaseFile();
        if (database == null) throw new IOException("SQLite Asistente database is not initialized");
        TeamPlayerDAO dao = new TeamPlayerDAO(new SqliteDatabase(database, true));
        Map<Integer, Usuario> owners = new HashMap<Integer, Usuario>();
        UserDAO userDao = new UserDAO(new SqliteDatabase(database, true));
        for (String login : userDao.listLogins()) {
            Usuario usuario;
            try {
                usuario = UsuarioBO.leer_usuario(login, false);
            } catch (IndexOutOfBoundsException | IllegalArgumentException malformedAccount) {
                // Some historical group-import placeholders are not complete
                // Usuario documents; use a transient team owner for those TIDs.
                continue;
            }
            if (usuario == null || usuario.getUsuario_principal() != null
                    || usuario.getDef_tid() == null || usuario.getDef_tid().intValue() <= 0) continue;
            if (!owners.containsKey(usuario.getDef_tid())) owners.put(usuario.getDef_tid(), usuario);
        }

        int migrated = 0;
        String[] recordTypes = {"PLAYER", "PLAYER_HISTORY", "JUVENILE", "JUVENILE_HISTORY"};
        for (Integer tidValue : dao.listManagedTeamIds()) {
            int tid = tidValue.intValue();
            Usuario owner = owners.get(tidValue);
            if (owner == null) owner = new Usuario(Integer.valueOf(tid), null);
            List<Integer> rounds = new ArrayList<Integer>();
            rounds.add(Integer.valueOf(0));
            rounds.addAll(dao.listBackupRounds(tid));

            for (Integer roundValue : rounds) {
                int round = roundValue.intValue();
                for (String recordType : recordTypes) {
                    Map<Integer, String> legacy = dao.load(tid, recordType, round);
                    if (legacy.isEmpty()) continue;
                    Map<Integer, TeamPlayerRecord> converted = convertir_registros_relacionales(
                            tid, recordType, legacy, owner, owner.getDef_equipo());
                    Map<Integer, TeamPlayerRecord> existing = dao.loadRelational(tid, recordType, round);
                    if (!existing.equals(converted)) {
                        dao.backfillRelationalSnapshot(tid, recordType, round, converted);
                    }
                    Map<Integer, TeamPlayerRecord> verified = dao.loadRelational(tid, recordType, round);
                    if (!verified.equals(converted)) {
                        throw new SQLException("Relational migration verification failed for tid " + tid
                                + ", recordType " + recordType + ", snapshotRound " + round);
                    }
                    migrated++;
                }
            }
        }
        return migrated;
    }

	public static void grabar_jugadores(List<Jugador> jugadores, int tid, int jornada_actual, boolean historico) throws IOException {
		Map<Integer, Integer> transferRounds = new LinkedHashMap<Integer, Integer>();
		try {
			for (Jugador jugador : jugadores) {
				if (jugador.getPid() > 0 && jugador.getJornada_traspaso() != null)
					transferRounds.put(jugador.getPid(), jugador.getJornada_traspaso());
			}
			team_player_dao().saveRelationalAndClearLegacy(tid,
					historico ? "PLAYER_HISTORY" : "PLAYER", crear_registros_relacionales(jugadores),
					transferRounds, null);
		} catch (SQLException e) {
			throw new IOException("Error guardando jugadores del equipo " + tid, e);
		} catch (IllegalArgumentException e) {
			throw new IOException("Datos de jugador inválidos al guardar el equipo " + tid, e);
		}
	}

	public static void grabar_juveniles(List<Juvenil> juveniles, int tid, int jornada_actual, boolean historico) throws IOException {
		try {
			team_player_dao().saveRelationalAndClearLegacy(tid,
					historico ? "JUVENILE_HISTORY" : "JUVENILE",
					crear_registros_relacionales(juveniles), null, null);
		} catch (SQLException e) {
			throw new IOException("Error guardando juveniles del equipo " + tid, e);
		} catch (IllegalArgumentException e) {
			throw new IOException("Datos de juvenil inválidos al guardar el equipo " + tid, e);
		}
	}

public static int obtener_jornada(DomNode pagina) {
		Integer week = Integer.valueOf(((DomText) pagina.getFirstByXPath("week/text()")).asText());
		Integer dia = Integer.valueOf(((DomText) pagina.getFirstByXPath("day/text()")).asText());
		int resta = dia >= 5 ? 0 : 1;
		// El día 5 es el jueves después del entrenamiento
		
		return week - resta;
	}
	
	// 0 = jueves, 6 = miércoles
	public static int obtener_dia(DomNode pagina) {
		return (Integer.valueOf(((DomText) pagina.getFirstByXPath("day/text()")).asText()) + 2) % 7;
	}

	// Asigna los minutos jugados a cada jugador en la última posición
	public static void calcular_minutos_entrenamiento(List<Jugador> jugadores, HashMap<String, String> minutos, Usuario usuario) {
		for (Jugador j : jugadores) {
			Jugador jugador = j;
			do {
				Integer ultimo_dia = null;
				jugador.setDemarcacion_entrenamiento(null);

				// PID_jornada_dia
				for (String clave : minutos.keySet()) {
					if (clave.startsWith(jugador.getPid() + "_" + jugador.getJornada() + "_")) {
						int dia = Integer.valueOf(clave.split("_")[2]);
						if (ultimo_dia == null || dia > ultimo_dia) {
							ultimo_dia = dia;
							jugador.setDemarcacion_entrenamiento(DEMARCACION.valueOf(minutos.get(clave).split("_")[1]));
						}
					}
				}

				jugador.setMinutos(0f);
				if (jugador.getDemarcacion_entrenamiento() != null) {
					// Recorremos todos los d�as de la semana desde el �ltimo d�a en que jug�
					for (int d = ultimo_dia; d >= 0; d--) {
						String min_dem = minutos.get(jugador.getPid() + "_" + jugador.getJornada() + "_" + d);
						if (min_dem != null) {
							String[] split = min_dem.split("_");
							DEMARCACION dem = DEMARCACION.valueOf(split[1]);
							
							// Si jugó en la demarcación del último día, sumamos los minutos
							if (dem == jugador.getDemarcacion_entrenamiento()) {
								int min = Integer.valueOf(split[0]);
								jugador.setMinutos(jugador.getMinutos() + min);
							} else {
								// Si no, terminamos aquí
								break;
							}
						}
					}
				}
				jugador = jugador.getOriginal();
			} while (jugador != null && jugador.getJornada().intValue() >= usuario.getDef_jornada().intValue());
		}
	}

/*	public static void obtener_entrenamiento_nuevo(int tid, Usuario usuario, int jornada_actual, List<Jugador> jugadores, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		XmlPage pagina = Navegador.getXmlPage(navegador, AsistenteBO.SOKKER_URL + "/xml/matches-team-" + tid + ".xml");
		ArrayList<DomNode> partidos = (ArrayList<DomNode>) pagina.getByXPath("//match");
		
		for (DomNode partido : partidos) {
			int week = obtener_jornada(partido);

			// Si el partido es posterior a la �ltima actualizaci�n...
			if (week >= usuario.getDef_jornada() - 1 && week <= jornada_actual) {
				if (((DomText) partido.getFirstByXPath("isFinished/text()")).asText().equals("1")) {
					Integer mid = new Integer(((DomText) partido.getFirstByXPath("matchID/text()")).asText());
					pagina = Navegador.getXmlPage(navegador, AsistenteBO.SOKKER_URL + "/xml/match-" + mid + ".xml");

					int leagueID = new Integer(((DomText) pagina.getFirstByXPath("//info/leagueID/text()")).asText());

					if (leagueID != ID_ARCADE && leagueID != ID_ARCADE_CUP) {
						for (Jugador j : jugadores) {
							DomNode nodoJugador = pagina.getFirstByXPath("//playerStats[playerID='" + j.getPid() + "']");
							if (nodoJugador != null) {
								int number = new Integer(((DomText) nodoJugador.getFirstByXPath("number/text()")).asText());
//								int timePlaying = new Integer(((DomText) nodoJugador.getFirstByXPath("timePlaying/text()")).asText());
//								int timeDefending = new Integer(((DomText) nodoJugador.getFirstByXPath("timeDefending/text()")).asText());
								int timeIn = new Integer(((DomText) nodoJugador.getFirstByXPath("timeIn/text()")).asText());
								int timeOut = new Integer(((DomText) nodoJugador.getFirstByXPath("timeOut/text()")).asText());
								DEMARCACION demarcacion = DEMARCACION.values()[new Integer(((DomText) nodoJugador.getFirstByXPath("formation/text()")).asText())];
//								int rating = new Integer(((DomText) nodoJugador.getFirstByXPath("rating/text()")).asText());
								
								// Si el jugador a�n no tiene una demarcaci�n asignada en el asistente, le ponemos esta por defecto
								if (j.getDemarcacion() == null) {
									j.setDemarcacion(demarcacion);
								}

								if (number <= 11 || timeIn > 0) {
									if (j.getDemarcacion_entrenamiento() == demarcacion) {
										float porcentaje_entrenamiento = obtener_porcentaje_entrenamiento_liga(tid, usuario, leagueID, navegador);
	
										float tiempo_total = timeIn > 90 ? 0f : ((timeOut == 0 || timeOut > 90 ? 90 : timeOut) - (timeIn == 0 ? 0 : timeIn - 1)) * porcentaje_entrenamiento;
										
										Jugador jug_semana = j.buscar_jornada(week);
										if (jug_semana != null) {
											int minutos = Util.invl(jug_semana.getMinutos());
											jug_semana.setMinutos(minutos + (int)((100 - minutos) * tiempo_total * 0.01f + 0.5f));
SERVLET_ASISTENTE._log_linea(usuario.getLogin(), "\t" + j.getPid() + " " + week + ": " + tiempo_total);
										}
									}
								}
							}
						}
					}
				}
			}
		}
		
		// Selecciones
		if (tid > NtdbBO.MAX_ID_SELECCION) {
			// Comprobamos si el jugador ha jugado un partido internacional
			for (Jugador j : jugadores) {
				// Si pertenece a la selecci�n
				if (j.getNt() > 0) {
					List<Jugador> jugadores_nt = new ArrayList<Jugador>();
					jugadores_nt.add(j);
					obtener_entrenamiento_nuevo(j.getPais() + (j.getNt() == 1 ? 0 : 400), usuario, jornada_actual, jugadores_nt, navegador);
				}
			}
		}
	}
*/	
	
	public static HashMap<String, String> obtener_entrenamiento(int tid, Usuario usuario, int jornada_actual, List<Jugador> jugadores, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		HashMap<String, String> minutos = new HashMap<String, String>();
		Map<Integer, Long> ultima_formacion_orden = new HashMap<Integer, Long>();
		Map<Integer, DEMARCACION> ultima_formacion = new HashMap<Integer, DEMARCACION>();
		
		XmlPage pagina = Navegador.getXmlPage(navegador, AsistenteBO.SOKKER_URL + "/xml/matches-team-" + tid + ".xml");
		ArrayList<DomNode> partidos = (ArrayList<DomNode>) pagina.getByXPath("//match");
		
		for (DomNode partido : partidos) {
			int week = obtener_jornada(partido);
			
			//////////////////////////////////////////
			int dia = obtener_dia(partido);
			//////////////////////////////////////////

			// Si el partido es posterior a la última actualización...
			if (week >= usuario.getDef_jornada() - 1 && week <= jornada_actual) {
				
				if (((DomText) partido.getFirstByXPath("isFinished/text()")).asText().equals("1")) {
					Integer mid = new Integer(((DomText) partido.getFirstByXPath("matchID/text()")).asText());
					pagina = Navegador.getXmlPage(navegador, AsistenteBO.SOKKER_URL + "/xml/match-" + mid + ".xml");

					int leagueID = new Integer(((DomText) pagina.getFirstByXPath("//info/leagueID/text()")).asText());

					if (leagueID != ID_ARCADE && leagueID != ID_ARCADE_CUP) {
						for (Jugador j : jugadores) {
							DomNode nodoJugador = pagina.getFirstByXPath("//playerStats[playerID='" + j.getPid() + "']");
							if (nodoJugador != null) {
								int number = new Integer(((DomText) nodoJugador.getFirstByXPath("number/text()")).asText());
//								int timePlaying = new Integer(((DomText) nodoJugador.getFirstByXPath("timePlaying/text()")).asText());
//								int timeDefending = new Integer(((DomText) nodoJugador.getFirstByXPath("timeDefending/text()")).asText());
								int timeIn = new Integer(((DomText) nodoJugador.getFirstByXPath("timeIn/text()")).asText());
								int timeOut = new Integer(((DomText) nodoJugador.getFirstByXPath("timeOut/text()")).asText());
								DEMARCACION demarcacion = DEMARCACION.values()[new Integer(((DomText) nodoJugador.getFirstByXPath("formation/text()")).asText())];
//								int rating = new Integer(((DomText) nodoJugador.getFirstByXPath("rating/text()")).asText());
								
								// Guardamos la formación más reciente del jugador, sin depender del orden
								// en el que Sokker devuelva los partidos.
								long orden_partido = ((long) week) * 7L + dia;
								Integer pid = Integer.valueOf(j.getPid());
								Long orden_anterior = ultima_formacion_orden.get(pid);
								if (orden_anterior == null || orden_partido > orden_anterior.longValue()) {
									ultima_formacion_orden.put(pid, Long.valueOf(orden_partido));
									ultima_formacion.put(pid, demarcacion);
								}
								
								if (number <= 11 || timeIn > 0) {
									float porcentaje_entrenamiento = obtener_porcentaje_entrenamiento_liga(tid, usuario, leagueID, navegador);
									int tiempo_total = (int) (timeIn > 90 ? 0f : ((timeOut == 0 || timeOut > 90 ? 90 : timeOut) - (timeIn == 0 ? 0 : timeIn - 1)) * porcentaje_entrenamiento);

									if (week >= JORNADA_NUEVO_ENTRENO) {
										if (j.getDemarcacion_entrenamiento() == demarcacion) {
											Jugador jug_semana = j.buscar_jornada(week);
											if (jug_semana != null) {
												jug_semana.setMinutos(Util.fnvl(jug_semana.getMinutos()));
												// Deshago la conversión de puntos de entrenamiento a efectividad y le sumo los nuevos puntos de entrenamiento
												float puntos_entrenamiento = jug_semana.getPuntos_entrenamiento() + tiempo_total;

												// Vuelvo a calcular la efectividad con la conversion inversa y limitada al 100%
								jug_semana.setMinutos(Jugador.getEfectividad_entrenamiento(puntos_entrenamiento, jug_semana.isEntrenamiento_avanzado()));
SERVLET_ASISTENTE._log_linea(usuario.getLogin(), "\t" + j.getPid() + " " + week + ": " + tiempo_total);
											}
										}
									} else {
										String clave = j.getPid() + "_" + week + "_" + dia;
	
//										int tiempo_total = timeIn > 90 ? 0 : (int) (((timeOut == 0 || timeOut > 90 ? 90 : timeOut) - (timeIn == 0 ? 0 : timeIn - 1)) * porcentaje_entrenamiento);
										minutos.put(clave, tiempo_total + "_" + demarcacion.name());
SERVLET_ASISTENTE._log_linea(usuario.getLogin(), "\t" + clave + ": " + tiempo_total);
									}
								}
							}
						}
					}
				}
			}
		}
		
		// Solo los jugadores sin etiqueta previa reciben la formación de su último partido.
		for (Jugador jugador : jugadores) {
			if (jugador.getDemarcacion() == null) {
				DEMARCACION demarcacion = ultima_formacion.get(Integer.valueOf(jugador.getPid()));
				if (demarcacion != null) jugador.setDemarcacion(demarcacion);
			}
		}
		
		// Selecciones
		if (tid > NtdbBO.MAX_ID_SELECCION) {
			// Comprobamos si el jugador ha jugado un partido internacional
			for (Jugador j : jugadores) {
				// Si pertenece a la selección
				if (j.getNt() > 0) {
					List<Jugador> jugadores_nt = new ArrayList<Jugador>();
					jugadores_nt.add(j);
					HashMap<String, String> minutos_nt = obtener_entrenamiento(j.getPais() + (j.getNt() == 1 ? 0 : 400), usuario, jornada_actual, jugadores_nt, navegador);
					
					for (String key : minutos_nt.keySet()) {
						minutos.put(key, minutos_nt.get(key));
					}
				}
			}
		}

		return minutos;
	}

	private static float obtener_porcentaje_entrenamiento_liga(int tid, Usuario usuario, int leagueID, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		try {
			if (tid < NtdbBO.MAX_ID_SELECCION) {			// NT
				if (leagueID == ID_NT_FRIENDLY) {
					return 0f;
				} else {
					return AsistenteBO.PORCENTAJE_OFICIALES / 90f;
				}
			} else {
				switch (leagueID) {
					case ID_FRIENDLY:
					case ID_FRIENDLY_CUP:
						return AsistenteBO.PORCENTAJE_AMISTOSOS / 90f;
					case ID_CHAMPIONS_CUP:
						return AsistenteBO.PORCENTAJE_OFICIALES / 90f;
					case ID_NT_FRIENDLY:
						return 0f;
					case ID_ARCADE:
					case ID_ARCADE_CUP:
						return 0f;
					default:
						XmlPage pagina = Navegador.getXmlPage(navegador, AsistenteBO.SOKKER_URL + "/xml/league-" + leagueID + ".xml");
						DomText domText = (DomText) pagina.getFirstByXPath("league/info/type/text()");
						if (domText == null) {
							// La liga no existe. Pas� con una reestructuraci�n de ligas -> lo tomo como oficial
							return AsistenteBO.PORCENTAJE_OFICIALES / 90f;
						} else {
							int tipo = new Integer(domText.asText());
							boolean oficial = new Integer(((DomText) pagina.getFirstByXPath("league/info/isOfficial/text()")).asText()) > 0;
							
							if (tipo == 0 && oficial	// Liga
									|| tipo == 1		// Copa
									|| tipo == 2		// Promoci�n
									|| tipo == 9		// Champions Cup
									|| tipo == 13) {		// International Cup
								return AsistenteBO.PORCENTAJE_OFICIALES / 90f;
							} else if (tipo == 0 && !oficial) {
								return AsistenteBO.PORCENTAJE_AMISTOSOS / 90f;
							} else if (tipo == 7) {		// Juniors
								return 0f;
							}
							
							throw new RuntimeException("Liga " + leagueID + ", tipo " + tipo + " desconocido");
						}
				}
			}
		} catch (Exception e) {
			throw new RuntimeException("Error al calcular el porcentaje de entrenamiento de la liga " + leagueID, e);
		}
	}

	/**
	 * Keeps club-specific player annotations when a player is refreshed or
	 * returns from the archive. These fields are not supplied by Sokker.
	 */
	static void copiar_configuracion_personal_jugador(Jugador destino, Jugador origen) {
		if (destino == null || origen == null) return;
		if (origen.getDemarcacion() != null) destino.setDemarcacion(origen.getDemarcacion());
		origen.addNotas(destino.getNotas());
		destino.setNotas(origen.getNotas());
		destino.setDestacar(origen.isDestacar());
		destino.setColor(origen.getColor());
		destino.setTalento(origen.getTalento());
	}

	public static Jugador combinar_jugadores(Jugador nuevo, Jugador historico) {
		// A new transfer boundary starts a new tenure. Its seller reference is
		// authoritative even when the seller account is not configured locally;
		// never inherit the previous tenure's account in that case.
		boolean nuevaEtapa = nuevo.getJornada_traspaso() != null;
		Usuario usuarioAnterior = nuevaEtapa ? nuevo.getUsuario2()
				: (nuevo.getUsuario2() != null ? nuevo.getUsuario2() : historico.getUsuario2());
		Integer jornadaTraspaso = nuevo.getJornada_traspaso() != null
				? nuevo.getJornada_traspaso() : historico.getJornada_traspaso();
		if (nuevaEtapa || usuarioAnterior != null) {
			// Transfer metadata belongs to the new tenure only. The archived chain
			// may contain snapshots from an earlier stay at this same club; applying
			// the new seller/boundary recursively would misattribute those weeks.
			nuevo.setUsuario2(usuarioAnterior);
		}
		if (jornadaTraspaso != null) {
			nuevo.setJornada_traspaso(jornadaTraspaso);
		}
		if (!nuevo.getJornada().equals(historico.getJornada())) {
			if (nuevo.getCondicion() != null) {
				// Si tiene valores y los valores públicos han cambiado, mantengo la demarcación antigua, las notas, etc
				copiar_configuracion_personal_jugador(nuevo, historico);
				if (nuevaEtapa) {
					nuevo.fusionar_historial_sin_rellenar(historico);
				} else {
					nuevo.anyadir_original(historico);
				}
				
				return nuevo;
			} else {
				// Si no, solo actualizo los valores públicos
				Jugador copia = new Jugador(historico);
				copia.copiar_valores_publicos(historico);
				copia.setOriginal(historico.getOriginal());
				historico.setOriginal(copia);
				historico.copiar_valores_publicos(nuevo);
				if (nuevaEtapa) {
					// This object becomes the new tenure root. The detached copy
					// inserted above remains the seller-owned snapshot; only the
					// promoted root changes owner and receives the new transfer edge.
					historico.setUsuario(nuevo.getUsuario());
					historico.setUsuario2(usuarioAnterior);
					historico.setJornada_traspaso(jornadaTraspaso);
				}

				return historico;
			}
		} else if (nuevo.getCondicion() != null) {
			// Si el nuevo tiene habilidades pero no ha variado el valor ni la forma, solo actualizamos las habilidades
			if (historico.getDemarcacion() != null) {
				nuevo.setDemarcacion(historico.getDemarcacion());
			}
			historico.addNotas(nuevo.getNotas());
			nuevo.setNotas(historico.getNotas());
			nuevo.setOriginal(historico.getOriginal());
			nuevo.setDestacar(historico.isDestacar());
			nuevo.setColor(historico.getColor());
			nuevo.setTalento(historico.getTalento());
			
			return nuevo;
		} else {
			// Solo actualizo tarjetas, nt, lesion, en_venta 
			historico.copiar_valores_publicos(nuevo);
			if (nuevaEtapa) {
				// The transfer week belongs to the destination. When the incoming
				// snapshot has no skills and shares the same round as the archived
				// root, promote that root in place rather than retaining the seller
				// as owner or duplicating a same-week snapshot.
				historico.setUsuario(nuevo.getUsuario());
				historico.setUsuario2(usuarioAnterior);
				historico.setJornada_traspaso(jornadaTraspaso);
			}

			return historico;
		}
	}
	
	public static Juvenil combinar_juveniles(Juvenil nuevo, Juvenil historico) {
		if (!nuevo.getJornada().equals(historico.getJornada())) {
			nuevo.setOriginal(historico);
			return nuevo;
		} else {
			// Actualizamos la edad por si estamos en la semana del cambio de edad
			historico.setEdad(nuevo.getEdad());
			return historico;
		}
	}

	public static List<Jugador> actualizar_equipo(Usuario _usuario, int jornada_actual, boolean incrementar_edad, boolean registro, WebClient navegadorXML, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
		return actualizar_equipo(_usuario, jornada_actual, incrementar_edad ? 1 : 0, registro, navegadorXML, navegador);
	}

	public static List<Jugador> actualizar_equipo(Usuario _usuario, int jornada_actual, int ajuste_edad, boolean registro, WebClient navegadorXML, WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
		List<Jugador> jugadores_actualizados = new ArrayList<Jugador>();
		boolean incrementar_edad = ajuste_edad > 0;
		
		int tid = _usuario.getDef_tid();
		File database = SqlitePersistence.getAsistenteDatabaseFile();
		if (database == null) throw new IOException("Asistente SQLite no está inicializado");
		long expectedUserUpdatedAt = UsuarioBO.obtener_ultima_actualizacion(_usuario.getLogin());
		TeamPlayerDAO playerDao = new TeamPlayerDAO(new SqliteDatabase(database, true));
		Map<Integer, String> expectedCurrentPlayers;
		Map<Integer, String> expectedHistoricalPlayers;
		Map<Integer, String> expectedCurrentJuniors;
		Map<Integer, String> expectedHistoricalJuniors;
		Map<Integer, Integer> expectedTransferRounds;
        Map<Integer, Integer> expectedTransferSellerTids;
        Map<Integer, TeamPlayerRecord> expectedTypedCurrentPlayers;
        Map<Integer, TeamPlayerRecord> expectedTypedHistoricalPlayers;
        Map<Integer, TeamPlayerRecord> expectedTypedCurrentJuniors;
        Map<Integer, TeamPlayerRecord> expectedTypedHistoricalJuniors;
        Map<Integer, TeamPlayerRecord> initialTypedCurrentPlayers;
        Map<Integer, TeamPlayerRecord> initialTypedHistoricalPlayers;
        Map<Integer, TeamPlayerRecord> initialTypedCurrentJuniors;
        Map<Integer, TeamPlayerRecord> initialTypedHistoricalJuniors;
		try {
			expectedCurrentPlayers = playerDao.load(tid, "PLAYER", 0);
			expectedHistoricalPlayers = playerDao.load(tid, "PLAYER_HISTORY", 0);
			expectedCurrentJuniors = playerDao.load(tid, "JUVENILE", 0);
			expectedHistoricalJuniors = playerDao.load(tid, "JUVENILE_HISTORY", 0);
            expectedTypedCurrentPlayers = playerDao.loadRelational(tid, "PLAYER");
            expectedTypedHistoricalPlayers = playerDao.loadRelational(tid, "PLAYER_HISTORY");
            expectedTypedCurrentJuniors = playerDao.loadRelational(tid, "JUVENILE");
            expectedTypedHistoricalJuniors = playerDao.loadRelational(tid, "JUVENILE_HISTORY");
			expectedTransferRounds = playerDao.loadTransferRounds(tid);
            expectedTransferSellerTids = playerDao.loadTransferSellerTids(tid);
            initialTypedCurrentPlayers = completar_registros_relacionales(tid, "PLAYER",
                    expectedCurrentPlayers, expectedTypedCurrentPlayers, _usuario, _usuario.getDef_equipo());
            initialTypedHistoricalPlayers = completar_registros_relacionales(tid, "PLAYER_HISTORY",
                    expectedHistoricalPlayers, expectedTypedHistoricalPlayers, _usuario, _usuario.getDef_equipo());
            initialTypedCurrentJuniors = completar_registros_relacionales(tid, "JUVENILE",
                    expectedCurrentJuniors, expectedTypedCurrentJuniors, _usuario, _usuario.getDef_equipo());
            initialTypedHistoricalJuniors = completar_registros_relacionales(tid, "JUVENILE_HISTORY",
                    expectedHistoricalJuniors, expectedTypedHistoricalJuniors, _usuario, _usuario.getDef_equipo());
		} catch (SQLException e) {
			throw new IOException("No se pudo leer el estado inicial del equipo " + tid, e);
		}
		Map<Integer, Integer> transferRounds = new LinkedHashMap<Integer, Integer>(expectedTransferRounds);
        Map<Integer, Integer> transferSellerTids = new LinkedHashMap<Integer, Integer>(expectedTransferSellerTids);
		
//		List<Jugador> jugadores_nuevos = AsistenteBO.obtener_jugadores(tid, jornada_actual, _usuario, navegador);
		List<Jugador> jugadores_nuevos;
		if (tid > NtdbBO.MAX_ID_SELECCION) {
			// El -1 corresponde al entrenamiento ya completado antes del cumpleaños, no al estado actual.
			// Conservamos el +1 histórico del jueves para el periodo que entrenará tras el cumpleaños.
			jugadores_nuevos = AsistenteDAO.obtener_entrenamiento(_usuario, jornada_actual, incrementar_edad, navegador);
		} else {
			jugadores_nuevos = AsistenteDAO.obtener_jugadores(tid, jornada_actual, incrementar_edad, _usuario, navegador);
		}

		// La experiencia del jugador solo se consulta al incorporarse a la plantilla.
		// Si no hay PID nuevos, no se realizan peticiones de transferencias.
		if (tid > NtdbBO.MAX_ID_SELECCION && !jugadores_nuevos.isEmpty()) {
			Set<Integer> reintentosPendientes;
			try {
				reintentosPendientes = playerDao.loadPendingTransferLookups(tid);
			} catch (SQLException e) {
				throw new IOException("No se pudieron leer los reintentos de procedencia del equipo " + tid, e);
			}
			Set<Integer> pidsExistentes = new HashSet<Integer>(expectedCurrentPlayers.keySet());
            pidsExistentes.addAll(expectedTypedCurrentPlayers.keySet());
			// A player already present in the roster is queried again only when a
			// previous transfer lookup failed and is explicitly pending.
			pidsExistentes.removeAll(reintentosPendientes);
			AsistenteDAO.TransferLookupResult lookup = AsistenteDAO.obtener_procedencia_traspasos_resultado(
					jugadores_nuevos, pidsExistentes, tid, navegador);
			Map<Integer, AsistenteDAO.TransferProvenance> procedencias = lookup.getProvenance();
			for (Entry<Integer, String> fallo : lookup.getFailures().entrySet()) {
				try {
					playerDao.markTransferLookupPending(tid, fallo.getKey().intValue(), fallo.getValue());
				} catch (SQLException e) {
					// Provenance is optional for this refresh; keep the roster update running.
					System.err.println("No se pudo guardar el reintento de traspaso para PID " + fallo.getKey() + ": " + e);
				}
				try {
					SERVLET_ASISTENTE._log_linea(_usuario.getLogin(), "No se pudo consultar el traspaso del jugador "
							+ fallo.getKey() + "; se reintentará en la próxima actualización: " + fallo.getValue());
				} catch (IOException ignored) {
					// Logging must not turn an optional provenance lookup into a failed roster refresh.
				}
			}
			for (Integer pidConsultado : lookup.getAttempted()) {
				if (!lookup.getFailures().containsKey(pidConsultado)) {
					try {
						if (procedencias.containsKey(pidConsultado)) {
							// A confirmed transfer supersedes a previous NONE result.
							playerDao.clearTransferLookupNone(tid, pidConsultado.intValue());
						} else {
							// Keep older transfer episodes, but hide them from the current roster.
							// Write NONE first so a failed write leaves PENDING in place.
							playerDao.markTransferLookupNone(tid, pidConsultado.intValue());
						}
						playerDao.clearTransferLookupPending(tid, pidConsultado.intValue());
					} catch (SQLException e) {
						System.err.println("No se pudo actualizar el estado de procedencia del PID " + pidConsultado + ": " + e);
					}
				}
			}
			List<Usuario> usuariosSA = null;
			Map<Integer, Usuario> cuentasVendedoras = new HashMap<Integer, Usuario>();
			Set<Integer> vendedoresResueltos = new HashSet<Integer>();
			for (Jugador nuevo : jugadores_nuevos) {
				AsistenteDAO.TransferProvenance procedencia = procedencias.get(nuevo.getPid());
				if (procedencia == null) continue;
				int sellerTid = procedencia.getSellerTid();
				int transferRound = procedencia.getTransferRound();
				transferRounds.put(nuevo.getPid(), Integer.valueOf(transferRound));
                transferSellerTids.put(nuevo.getPid(), Integer.valueOf(sellerTid));
				nuevo.setJornada_traspaso(Integer.valueOf(transferRound));

				if (vendedoresResueltos.add(Integer.valueOf(sellerTid))) {
					if (usuariosSA == null) usuariosSA = UsuarioBO.leer_usuarios();
					Usuario cuentaVendedora = null;
					for (Usuario candidato : usuariosSA) {
						if (candidato.getUsuario_principal() == null
                                && Integer.valueOf(sellerTid).equals(candidato.getTid())) {
							if (cuentaVendedora != null) {
								throw new IOException("Hay varias cuentas de Sokker Asistente para el club vendedor " + sellerTid);
							}
							cuentaVendedora = candidato;
						}
					}
					if (cuentaVendedora != null) cuentasVendedoras.put(Integer.valueOf(sellerTid), cuentaVendedora);
				}
				Usuario cuentaVendedora = cuentasVendedoras.get(Integer.valueOf(sellerTid));
				if (cuentaVendedora != null) nuevo.setUsuario2(cuentaVendedora);
				cargar_historial_compartido_traspaso_seguro(nuevo, Integer.valueOf(sellerTid));
			}
		}

        // Prefer normalized player rows when their PID set is complete.
        // The serialized maps remain a one-way fallback while old installations
        // are being lazily backfilled.
        List<Jugador> jugadores = new ArrayList<Jugador>();
        boolean typedCurrentComplete = !initialTypedCurrentPlayers.isEmpty()
                && (expectedCurrentPlayers.isEmpty()
                        || initialTypedCurrentPlayers.keySet().equals(expectedCurrentPlayers.keySet()));
        if (typedCurrentComplete) {
            for (TeamPlayerRecord record : initialTypedCurrentPlayers.values()) {
                Jugador jugador = record.toEntity(_usuario, null);
                Integer transferRound = transferRounds.get(Integer.valueOf(record.pid));
                if (transferRound != null) jugador.setJornada_traspaso(transferRound);
                jugador.setEquipo(_usuario.getDef_equipo());
                jugadores.add(jugador);
            }
        } else {
            for (Entry<Integer, String> record : expectedCurrentPlayers.entrySet()) {
                Jugador jugador = new Jugador(record.getKey(), Arrays.asList(record.getValue().split(",", -1)),
                        true, null, null, _usuario, null, null);
                Integer transferRound = transferRounds.get(record.getKey());
                if (transferRound != null) jugador.setJornada_traspaso(transferRound);
                jugador.setEquipo(_usuario.getDef_equipo());
                jugadores.add(jugador);
            }
        }
        List<Jugador> jugadores_historico = new ArrayList<Jugador>();
        boolean typedHistoryComplete = !initialTypedHistoricalPlayers.isEmpty()
                && (expectedHistoricalPlayers.isEmpty()
                        || initialTypedHistoricalPlayers.keySet().equals(expectedHistoricalPlayers.keySet()));
        if (typedHistoryComplete) {
            for (TeamPlayerRecord record : initialTypedHistoricalPlayers.values()) {
                Jugador jugador = record.toEntity(_usuario, null);
                Integer transferRound = expectedTransferRounds.get(Integer.valueOf(record.pid));
                if (transferRound != null) jugador.setJornada_traspaso(transferRound);
                jugador.setEquipo(_usuario.getDef_equipo());
                jugadores_historico.add(jugador);
            }
        } else {
            for (Entry<Integer, String> record : expectedHistoricalPlayers.entrySet()) {
                Jugador jugador = new Jugador(record.getKey(), Arrays.asList(record.getValue().split(",", -1)),
                        true, null, null, _usuario, null, null);
                Integer transferRound = expectedTransferRounds.get(record.getKey());
                if (transferRound != null) jugador.setJornada_traspaso(transferRound);
                jugador.setEquipo(_usuario.getDef_equipo());
                jugadores_historico.add(jugador);
            }
        }
        // These objects were loaded from the persisted pre-update state. Restore
        // their seller references from that same snapshot; transferSellerTids may
        // already contain the incoming tenure and must not rewrite the old root.
        restaurar_cuentas_vendedoras(jugadores, jugadores_historico, expectedTransferSellerTids);
        cargar_historial_compartido_traspasos(jugadores, expectedTransferSellerTids);
        cargar_historial_compartido_traspasos(jugadores_historico, expectedTransferSellerTids);

		// Añado o actualizo jugadores
		for (Jugador nuevo : jugadores_nuevos) {
if (nuevo.getLesion() > 0) {
	SERVLET_ASISTENTE._log_linea(_usuario.getLogin(), "\tLesión " + nuevo.getPid() + ": " + nuevo.getLesion());
}			
			Jugador anyadir = nuevo;
			if (jugadores != null && jugadores.contains(nuevo)) {
				Jugador j = jugadores.get(jugadores.indexOf(nuevo));
//				while (j != null && j.getJornada() > _usuario.getDef_jornada()) {
//					j = j.getOriginal();
//				}
				if (j != null) {
					anyadir = combinar_jugadores(nuevo, j);
				}
			}

			jugadores_actualizados.add(anyadir);
		}
		
		// Jugadores que ya no pertenecen al equipo
		for (Jugador j : jugadores) {
			boolean ascender = j.getPid() > 0 && tid < NtdbBO.MAX_ID_SELECCION && tid > NtdbBO.DIF_NT_U21 && j.getEdad() > 21;
			
			if (j.getPid() > 0 && !jugadores_nuevos.contains(j) || ascender) {
				Jugador actualizado = AsistenteDAO.obtener_jugador(j.getPid(), tid < NtdbBO.MAX_ID_SELECCION, jornada_actual, incrementar_edad, _usuario, navegador);
				if (actualizado == null) {
					// Archivo los jugadores despedidos
					jugadores_historico.add(j);
				} else {
					actualizado = combinar_jugadores(actualizado, j);
					if (tid < NtdbBO.MAX_ID_SELECCION && !ascender) {
						// Actualizo a los jugadores no seleccionados actualmente
						jugadores_actualizados.add(actualizado);
					} else {
						// Archivo los jugadores vendidos o aquellos de la U21 con más de 21 años
						jugadores_historico.add(actualizado);
					}
				}
			}
		}

		// Solo permitida para usuarios plus
		if (AsistenteDAO.es_plus(navegador)) {
			// Entrenamientos pasados
			AsistenteDAO.obtener_entrenamientos_pasados(tid, _usuario, jornada_actual, jugadores_actualizados, navegador);
		} else {
			// Esta semana
			for (Jugador j : jugadores_actualizados) {
				// NOTA: es necesario actualizar a 50 minutos los jugadores con entrenamiento avanzado, por si no juegan durante la semana, que tengan esos minutos
				// Dio algún problema y lo quité. Ahora lo he vuelto a dejar como estaba, pero no recuerdo cuál era el problema exactamente
				j.prepararacion_entrenamiento(null, j.isEntrenamiento_avanzado());
			}
		
			HashMap<String, String> minutos = obtener_entrenamiento(tid, _usuario, jornada_actual, jugadores_actualizados, navegadorXML);
			if (jornada_actual < JORNADA_NUEVO_ENTRENO) {
				calcular_minutos_entrenamiento(jugadores_actualizados, minutos, _usuario);
			}
		}
		
		// Repesca
		for (Jugador j : jugadores_actualizados) {
			j.setEquipo(_usuario.getDef_equipo());
			
			// Si el jugador está en el histórico, lo repescamos
			if (jugadores_historico.contains(j)) {
				Jugador historico = jugadores_historico.get(jugadores_historico.indexOf(j));
//System.out.println(j.getNombre() + " " + jugadores_historico.indexOf(j));
				// Sokker does not return the club's manual player annotations.
				// Restore them before merging the old tenure's snapshots.
				copiar_configuracion_personal_jugador(j, historico);
				// The missing interval belongs to the club(s) where the player
				// was between tenures. Never synthesize those weeks as training
				// snapshots of the account to which he has now returned.
				j.fusionar_historial_sin_rellenar(historico);
				jugadores_historico.remove(historico);
			}
		}
		
		// Actualizamos jornada, país, nombre del equipo y tipo de entrenamiento
		int jornada_anterior = _usuario.getDef_jornada();
		EquipoBO.obtener_datos_equipo(_usuario, jornada_anterior, jornada_actual, navegadorXML);
		
		// Actualizamos entrenadores
		AsistenteBO.leer_entrenadores(_usuario, jornada_anterior, navegadorXML);

		// Juveniles
		List<Juvenil> juveniles_nuevos = obtener_juveniles(jornada_actual, incrementar_edad, _usuario, navegadorXML);
		if (ajuste_edad < 0) {
			for (Juvenil juvenil : juveniles_nuevos) {
				juvenil.setEdad(juvenil.getEdad() + ajuste_edad);
			}
		}
        List<Juvenil> juveniles = new ArrayList<Juvenil>();
        boolean typedJuniorsComplete = !initialTypedCurrentJuniors.isEmpty()
                && (expectedCurrentJuniors.isEmpty()
                        || initialTypedCurrentJuniors.keySet().equals(expectedCurrentJuniors.keySet()));
        if (typedJuniorsComplete) {
            for (TeamPlayerRecord record : initialTypedCurrentJuniors.values())
                juveniles.add((Juvenil) record.toEntity(_usuario, null));
        } else {
            for (Entry<Integer, String> record : expectedCurrentJuniors.entrySet()) {
                juveniles.add(new Juvenil(record.getKey(), Arrays.asList(record.getValue().split(",", -1)),
                        true, null, _usuario));
            }
        }
        List<Juvenil> juveniles_historico = new ArrayList<Juvenil>();
        boolean typedJuniorHistoryComplete = !initialTypedHistoricalJuniors.isEmpty()
                && (expectedHistoricalJuniors.isEmpty()
                        || initialTypedHistoricalJuniors.keySet().equals(expectedHistoricalJuniors.keySet()));
        if (typedJuniorHistoryComplete) {
            for (TeamPlayerRecord record : initialTypedHistoricalJuniors.values())
                juveniles_historico.add((Juvenil) record.toEntity(_usuario, null));
        } else {
            for (Entry<Integer, String> record : expectedHistoricalJuniors.entrySet()) {
                juveniles_historico.add(new Juvenil(record.getKey(), Arrays.asList(record.getValue().split(",", -1)),
                        true, null, _usuario));
            }
        }
		List<Juvenil> juveniles_actualizados = new ArrayList<Juvenil>();
		
		// Añado o actualizo juveniles
/*		if (registro) {
			// NOTA: los no plus solo reciben unas 11 semanas. Por eso solo lo uso al registrarte
			for (Juvenil nuevo : juveniles_nuevos) {
				AsistenteDAO.obtener_juvenil(nuevo, navegador);
			}
			juveniles_actualizados = juveniles_nuevos;
		} else {
*/			for (Juvenil nuevo : juveniles_nuevos) {
				Juvenil anyadir = nuevo;
				if (juveniles != null) {
					if (juveniles.contains(nuevo)) {
						Juvenil j = juveniles.get(juveniles.indexOf(nuevo));
						anyadir = combinar_juveniles(nuevo, j);
					}
				}
				
				// Obtenemos semanas previas
				AsistenteDAO.obtener_juvenil(anyadir, navegador);
	
				juveniles_actualizados.add(anyadir);
//			}
		}
		
		// Archivamos los juveniles desaparecidos
		juveniles.removeAll(juveniles_actualizados);
		juveniles_historico.addAll(juveniles);

		// Los cuatro conjuntos tipados y el marcador de jornada se confirman en una única transacción.
		Map<Integer, TeamPlayerRecord> typedCurrentPlayers = crear_registros_relacionales(jugadores_actualizados);
		Map<Integer, TeamPlayerRecord> typedHistoricalPlayers = crear_registros_relacionales(jugadores_historico);
		Map<Integer, TeamPlayerRecord> typedCurrentJuniors = crear_registros_relacionales(juveniles_actualizados);
		Map<Integer, TeamPlayerRecord> typedHistoricalJuniors = crear_registros_relacionales(juveniles_historico);
        // Commit all known provenance, including players archived in PLAYER_HISTORY.
		synchronized (UsuarioBO.class) {
			UserDAO.SaveData userData;
			_usuario.setDef_jornada(jornada_actual);
			try {
				userData = UsuarioBO.preparar_guardado(_usuario);
			} finally {
				_usuario.setDef_jornada(jornada_anterior);
			}
			try {
				new AsistenteUpdateDAO(new SqliteDatabase(database, true)).saveTyped(tid,
					expectedCurrentPlayers, expectedHistoricalPlayers, expectedCurrentJuniors, expectedHistoricalJuniors,
					expectedTransferRounds, expectedTransferSellerTids, transferRounds, transferSellerTids,
					expectedTypedCurrentPlayers, expectedTypedHistoricalPlayers,
					expectedTypedCurrentJuniors, expectedTypedHistoricalJuniors,
					typedCurrentPlayers, typedHistoricalPlayers, typedCurrentJuniors, typedHistoricalJuniors,
					userData, expectedUserUpdatedAt);
				_usuario.setDef_jornada(jornada_actual);
			} catch (SQLException e) {
				throw new IOException("No se pudo confirmar la actualización completa del equipo " + tid, e);
			}
		}
		
		// Envío jugadores a las NTDB
		if (tid > NtdbBO.MAX_ID_SELECCION && _usuario.isNtdb()) {
			new Thread() {
				@Override
				public void run() {
					try {
						// No importa qué navegador pasar, es para conectar con la BD externa
						NtdbBO.enviar_jugadores(navegador, _usuario, jugadores_nuevos, jornada_actual);
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
				}
			}.start();
		}
		
		return jugadores_actualizados;
	}

		public static List<Juvenil> leer_juveniles(int tid, boolean historico, Usuario usuario) {
		return leer_juveniles(tid, historico, usuario, null, null);
	}

	public static List<Juvenil> leer_juveniles(int tid, boolean historico, Usuario usuario, Set<String> nombres) {
		return leer_juveniles(tid, historico, usuario, nombres, null);
	}

	public static List<Juvenil> leer_juveniles(int tid, boolean historico, Usuario usuario,
			Set<String> nombres, Integer jornada) {
		List<Juvenil> juveniles = new ArrayList<Juvenil>();
		String tipo = historico ? "JUVENILE_HISTORY" : "JUVENILE";
		int snapshotRound = jornada == null ? 0 : jornada;
		try {
			TeamPlayerDAO dao = team_player_dao();
			Map<Integer, String> legacy = dao.load(tid, tipo, snapshotRound);
			Map<Integer, TeamPlayerRecord> relational = dao.loadRelational(tid, tipo, snapshotRound);
			boolean useRelational = !relational.isEmpty()
					&& (legacy.isEmpty() || relational.keySet().equals(legacy.keySet()));
			if (useRelational) {
				for (TeamPlayerRecord record : relational.values()) {
					if (!record.junior)
						throw new IllegalStateException("Non-junior record in " + tipo + " for PID " + record.pid);
					Juvenil juvenil = (Juvenil) record.toEntity(usuario, null);
					if (nombres == null || nombres.contains(juvenil.getNombre())) juveniles.add(juvenil);
				}
			} else {
				List<Juvenil> imported = new ArrayList<Juvenil>();
				for (Entry<Integer, String> record : legacy.entrySet()) {
					String serialized = record.getValue();
					imported.add(new Juvenil(record.getKey(),
							Arrays.asList(serialized.split(",", -1)), true, null, usuario));
				}
				if (!imported.isEmpty()) {
					try {
						dao.backfillRelationalSnapshot(tid, tipo, snapshotRound, crear_registros_relacionales(imported));
					} catch (Exception migrationError) {
						try {
							SERVLET_ASISTENTE._log_linea("_EXCEPTIONS",
									"__TID: " + tid + "__ No se pudo completar el backfill relacional de juveniles: "
									+ migrationError + "\n");
						} catch (Exception ignored) { }
					}
				}
				for (Juvenil juvenil : imported)
					if (nombres == null || nombres.contains(juvenil.getNombre())) juveniles.add(juvenil);
			}
			return juveniles;
		} catch (SQLException e) {
			throw new IllegalStateException("Error leyendo los juveniles del equipo " + tid, e);
		} catch (IOException e) {
			throw new IllegalStateException("Persistencia SQLite no disponible para los juveniles del equipo " + tid, e);
		}
	}

protected static List<Juvenil> obtener_juveniles(int jornada_actual, boolean incrementar_edad, Usuario usuario, WebClient navegador) {
		List<Juvenil> juveniles = new ArrayList<Juvenil>();

		try {
			XmlPage pagina = navegador.getPage(AsistenteBO.SOKKER_URL + "/xml/juniors.xml");

			List<Map<String, String>> juniors = SokkerLegacyXmlParser.parseElements(
					pagina.getWebResponse().getContentAsString(), "junior");
			for (Map<String, String> junior : juniors) {
				int pid = Integer.valueOf(SokkerLegacyXmlParser.required(junior, "ID").trim());
				String nombre = SokkerLegacyXmlParser.required(junior, "name")
						+ " " + SokkerLegacyXmlParser.required(junior, "surname");
				int edad = Integer.valueOf(SokkerLegacyXmlParser.required(junior, "age").trim()) + (incrementar_edad ? 1 : 0);
				int skill = Integer.valueOf(SokkerLegacyXmlParser.required(junior, "skill").trim());
				int weeks = Integer.valueOf(SokkerLegacyXmlParser.required(junior, "weeks").trim());
				boolean formation = Util.stringToBoolean(SokkerLegacyXmlParser.required(junior, "formation").trim());
				
				Juvenil j = new Juvenil(pid, nombre, jornada_actual, edad, skill, weeks, formation, usuario);
				juveniles.add(j);
			}
		} catch (Exception e) {
			throw new RuntimeException("Error al leer juveniles", e);
		}

		return juveniles;
	}

	public static void calcular(List<Jugador> jugadores, Usuario usuario) {
		if (usuario.getDef_tid() > NtdbBO.MAX_ID_SELECCION) {
			for (Jugador j : jugadores) {
				j.calcular_entrenamiento2();
				j.calcular_talento2();
			}
		}
	}
	
	/**
	 * Comprueba si el equipo se ha actualizado esta semana
	 * 
	 * @param request
	 * @param usuario
	 * @param *jornada_actual
	 */
	private static final long CACHE_JORNADA_ACTUAL_MS = 5L * 60L * 1000L;
	private static volatile Integer jornada_actual_cache;
	private static volatile long jornada_actual_cache_timestamp;

	private static Integer obtener_jornada_actual_cacheada(HttpServletRequest request) throws Exception {
		long ahora = System.currentTimeMillis();
		Integer jornada = jornada_actual_cache;
		if (jornada != null && ahora - jornada_actual_cache_timestamp < CACHE_JORNADA_ACTUAL_MS) {
			return jornada;
		}

		// Evita que varias peticiones simultáneas abran sesiones Sokker para consultar la misma jornada.
		synchronized (AsistenteBO.class) {
			ahora = System.currentTimeMillis();
			jornada = jornada_actual_cache;
			if (jornada != null && ahora - jornada_actual_cache_timestamp < CACHE_JORNADA_ACTUAL_MS) {
				return jornada;
			}

			final Integer[] jornada_obtenida = { null };
			// La autenticación JSON y la autenticación XML son independientes.
			new Navegador(true, request) {
				@Override
				protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException {
					jornada_obtenida[0] = obtener_jornada(navegador);
				}
			};

			if (jornada_obtenida[0] != null) {
				jornada_actual_cache = jornada_obtenida[0];
				jornada_actual_cache_timestamp = System.currentTimeMillis();
			}
			return jornada_obtenida[0];
		}
	}

	public static void setActualizado(HttpServletRequest request, Usuario usuario, Integer jornada_actual) {
		try {
			if (jornada_actual == null) {
				jornada_actual = obtener_jornada_actual_cacheada(request);
			}
			if (jornada_actual != null) {
				request.setAttribute("actualizado", jornada_actual.equals(usuario.getDef_jornada()));
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	public static String listar_usuarios() throws UnsupportedEncodingException {
		String[] archivos = UsuarioBO.obtener_usuarios();
		List<String> pendientes = UsuarioBO.obtener_usuarios_con_borrado_solicitado();
		Set<String> pendientesSet = new HashSet<String>(pendientes);

		String salida = "Total: " + archivos.length + "<br/>"
				+ "<label id='' for='reset_intentos'><input type='checkbox' id='reset_intentos' /> Resetear</label><br/>";

		if (!pendientes.isEmpty()) {
			salida += "<strong>Pending account deletion requests</strong><br/>";
			for (String usuario : pendientes) {
				salida += "<a href='asistente/login_como?usuario=" + URLEncoder.encode(usuario, "UTF-8") + "'>" + usuario + "</a>"
						+ " <a href='asistente/examinar_usuario?usuario=" + URLEncoder.encode(usuario, "UTF-8") + "'><i class=\"fa-solid fa-binoculars azul\"></i></a><br/>";
			}
			salida += "<hr/>";
		}

		Arrays.sort(archivos);
		for (String s : archivos) {
			try {
				String usuario = s.split(".properties")[0].substring(1);
				if (pendientesSet.contains(usuario)) continue;
				Date fecha = new Date(UsuarioBO.obtener_ultima_actualizacion(usuario));
				Usuario usr = UsuarioBO.leer_usuario(usuario, false);
				salida += Util.dateToString(fecha)
						+ " <a href='javascript:void(0)' onclick=\"location.href='asistente/login_como?usuario=" + URLEncoder.encode(usuario, "UTF-8") + "&reset_intentos=' + $('#reset_intentos').val()\">" + usuario + "</a> ";
				salida += "[" + usr.getTid() + "]"
						+ " <a href='javascript:void(0)' onclick=\"location.href='asistente/examinar_usuario?usuario=" + URLEncoder.encode(usuario, "UTF-8") + "'\"><i class=\"fa-solid fa-binoculars azul\"></i></a> <br/>";
			} catch (Exception e) {
				e.printStackTrace();
				salida += "-- Error leyendo " + s + "<br />";
			}
		}
		return salida;
	}

	public static String listar_jornadas(Usuario usuario) {
		String salida = "<select onchange=\"location.href = 'asistente/backup?jornada=' + this.value + '&recuperar=' + ($('#recuperar:checked').val() || '')\">";
		salida += "<option></option>";
		
		String[] backups = UsuarioBO.obtener_backups(usuario.getDef_tid());
		if (backups != null) {
			for (String backup : backups) {
				salida += "<option>" + backup.split("_")[1].split("\\.")[0] + "</option>";
			}
		}
		salida += "</select>";
		
		return salida;
	}
	
	public static void codificar_passwords() throws IOException {
		for (String archivo : UsuarioBO.obtener_usuarios()) {
			if (!archivo.endsWith(".properties")) continue;
			String login = archivo.substring(1, archivo.length() - ".properties".length());
			if (!login.equals("terrion")) {
				Usuario usuario = UsuarioBO.leer_usuario(login, false);
				if (usuario != null) {
					usuario.setPassword(Util.getMD5(usuario.getPassword()));
					UsuarioBO.grabar_usuario(usuario);
				}
			}
		}
	}

	public static Set<Integer> buscar_selecciones() {
		Set<Integer> selecciones = new HashSet<Integer>();
		for (String archivo : obtener_equipos()) {
			try {
				int id = Integer.parseInt(archivo.substring(0, archivo.length() - ".properties".length()));
				if (id < 1000) selecciones.add(id > 400 ? id - 400 : id);
			} catch (NumberFormatException e) {
				// Solo los documentos cuyo nombre es un TID representan equipos.
			}
		}
		return selecciones;
	}

	public static String[] obtener_equipos() {
		try {
			List<Integer> tids = team_player_dao().listTeamIds();
			List<String> equipos = new ArrayList<String>();
			for (Integer tid : tids) equipos.add(tid + ".properties");
			return equipos.toArray(new String[equipos.size()]);
		} catch (Exception e) {
			throw new IllegalStateException("No se pueden listar equipos desde SQLite", e);
		}
	}

	public static String[] obtener_ultimos_equipos() {
		Calendar limite = Calendar.getInstance();
		limite.add(Calendar.DAY_OF_MONTH, -7);
		try {
			List<Integer> tids = team_player_dao().listRecentTeamIds(limite.getTimeInMillis());
			List<String> equipos = new ArrayList<String>();
			for (Integer tid : tids) equipos.add(tid + ".properties");
			return equipos.toArray(new String[equipos.size()]);
		} catch (Exception e) {
			throw new IllegalStateException("No se pueden listar equipos recientes desde SQLite", e);
		}
	}

	public static String getDatos_estadistica_forma(boolean todos, boolean jugando) {
		// Leo todos los equipos y sus jugadores
		List<Jugador> jugadores = new ArrayList<Jugador>();
		String[] archivos = AsistenteBO.obtener_ultimos_equipos();

		for (String archivo : archivos) {
			Integer tid = Integer.valueOf(archivo.split(".properties")[0]);
			jugadores.addAll(AsistenteBO.leer_jugadores(tid, null, false, null/*usuario*/));
		}

		HashMap<Integer, Integer> hm = new HashMap<Integer, Integer>();
		for (Jugador j : jugadores) {
			if (j.getForma() != null) {
				boolean ok = false;
				if (!todos) {
					Jugador original = j.getOriginal();
					int jornada = j.getJornada();
					for (int i = 0; i < 10; i++) {
						if (original != null && jornada - 1 == original.getJornada()) {
							jornada = original.getJornada();
							if (jugando && original.getMinutos() >= 90f
								|| !jugando && original.getMinutos() == 0f) {
								ok = true;
							} else {
								ok = false;
								break;
							}
							original = original.getOriginal();
						} else {
							ok = false;
							break;
						}
					}
				}
				
				if (todos || ok) {
					hm.put(j.getForma(), hm.getOrDefault(j.getForma(), 0) + 1);
				}
			}
		}

		List<String> datos = new ArrayList<String>();
		List<String> hTicks = new ArrayList<String>();

		int maximo = 0;
		for (int i : hm.keySet()) {
			datos.add("[" + i + "," + hm.get(i) + ",false]");
			hTicks.add("{'v':" + i + ",'f':'" + i + "'}");
			maximo = Math.max(maximo, hm.get(i));
		}

		return "[" + String.join(",", datos) + "]," + "[" + String.join(",", hTicks) + "]," + 0 + "," + maximo + "," + 0 + "," + 18 + ",null"; // 0 = max_jornada
	}

	public static String getDatos_estadisticas_entrenamientos(int pos) {
		// Leo todos los usuarios
		List<Usuario> usuarios = UsuarioBO.leer_ultimos_usuarios(7);

		HashMap<TIPO_ENTRENAMIENTO, Integer> hm = new HashMap<>();
		for (Usuario u : usuarios) {
			TIPO_ENTRENAMIENTO tipo = u.getTipo_entrenamiento(pos).get(u.getJornada());
			if (tipo != null) {
				hm.put(tipo, hm.getOrDefault(tipo, 0) + 1);
			}
		}

		List<String> datos = new ArrayList<String>();
		List<String> hTicks = new ArrayList<String>();

		int maximo = 0;
		for (TIPO_ENTRENAMIENTO t : hm.keySet()) {
			datos.add("[" + t.ordinal() + "," + hm.get(t) + ",false]");
			hTicks.add("{'v':" + t.ordinal() + ",'f':'" + t.getIngles() + "'}");
			maximo = Math.max(maximo, hm.get(t));
		}

		return "[" + String.join(",", datos) + "]," + "[" + String.join(",", hTicks) + "]," + 0 + "," + maximo + "," + 0 + "," + 18 + ",null"; // 0 = max_jornada
	}

	public static List<Jugador> leer_jugadores_y_usuarios() {
		// Leo todos los equipos y sus jugadores
		List<Jugador> jugadores = new ArrayList<Jugador>();
		String[] archivos = AsistenteBO.obtener_equipos();

		List<Usuario> usuarios = UsuarioBO.leer_usuarios();
		
		for (String archivo : archivos) {
			Integer tid = Integer.valueOf(archivo.split(".properties")[0]);
			if (tid > NtdbBO.MAX_ID_SELECCION) {
				List<Jugador> lista = AsistenteBO.leer_jugadores(tid, null, false, null/*usuario*/);

				for (Usuario usuario : usuarios) {
					if (usuario.getTid().equals(tid)) {
						Iterator<Jugador> it = lista.iterator();
						while (it.hasNext()) {
							Jugador j = it.next();
							if (j.getPid() <= 0) {	// Jugador de prueba
								it.remove();
							} else {
								j.setUsuario_recursivo(usuario);
							}
						}
						AsistenteBO.calcular(lista, usuario);
						jugadores.addAll(lista);
						break;
					}
				}
			}
		}
		
		return jugadores;
	}

	public static void exportar_todo() {
		// Leo todos los equipos y sus jugadores
		List<Jugador> jugadores = leer_jugadores_y_usuarios();
		Collections.shuffle(jugadores);
		
		int i = 1;
		for (Jugador j : jugadores) {
			while (j != null && j.getPid() > 0 && j.getJornada() > 1025) {
				if (j.getLesion() < 7
						&& j.getDemarcacion_entrenamiento() != null 
						&& j.getUsuario().getEntrenador_principal().get(j.getJornada()) != null) {
					List<String> linea = new ArrayList<>();
					linea.add(i+"");
					linea.add(j.getJornada()+"");
					linea.add(j.getEdad()+"");
					linea.add(j.getMinutos()+"");
					linea.add(j.getDemarcacion_entrenamiento()+"");
					TIPO_ENTRENAMIENTO tipo = j.getUsuario().getTipo_entrenamiento(j.getDemarcacion_entrenamiento().ordinal()).get(j.getJornada());
					linea.add(tipo+"");
					linea.add(j.getValor_habilidad(tipo)+"");
					linea.add(j.getUsuario().getEntrenador_principal().get(j.getJornada()).getValor_habilidad(tipo)+"");
					linea.add(j.getUsuario().getNivel_asistentes().get(j.getJornada())+"");
					System.out.println(String.join(",", linea));
				}
				j = j.getOriginal();
			}
			i++;
		}
	}
				
	public static void getDatos_estadisticas_entrenamiento() {
		// Leo todos los equipos y sus jugadores
		List<Jugador> jugadores = leer_jugadores_y_usuarios();

		List<Float> puntos_e = new ArrayList<Float>();

		for (TIPO_ENTRENAMIENTO habilidad : TIPO_ENTRENAMIENTO.values()) {
			if (habilidad != TIPO_ENTRENAMIENTO.Condicion) {
		
				for (Jugador j : jugadores) {
					List<Entrenamiento> entrenamientos = j.total_entrenamientos2.get(habilidad);
					if (entrenamientos != null && entrenamientos.size() > 1) {
						for (Entrenamiento e : entrenamientos) {
							// Cuento a partir de la jornada 1025 ya que es el inicio de la temporada donde aumentaron el entrenamiento residual y de formación
							if (!e.abierto_izq && !e.abierto_der && e.jornadas.get(e.jornadas.size() - 1).getJornada() >= 1025) {
								boolean ok = false;
								for (Float f : e.puntos_entrenamiento) {
									if (f == 0f ) {
										ok = false;
										break;
									} else {
										ok = true;
									}
								}
		
								if (ok) {
									float exponente_edad = e.jornadas.get(0).getEdad() - 16;
									float exponente_habilidad = e.valor_habilidad;
									float suma = (float) (Util.sumar(e.puntos_entrenamiento) * Math.pow(Jugador.BASE_TALENTO_EDAD, -exponente_edad) * Math.pow(Jugador.BASE_TALENTO_HABILIDAD, -exponente_habilidad));
									puntos_e.add(suma);
								}
							}
						}
					}
				}
	
				System.out.println(habilidad + ": " + Util.sumar(puntos_e) / puntos_e.size() + " (" + puntos_e.size() + ")");
			}
		}
	}
	
	public static String exportar_jugadores(List<Jugador> jugadores) {
		if (jugadores != null && jugadores.size() > 0) {
			if (jugadores.get(0) instanceof Juvenil) {
				String nombre = Util.getTexto(jugadores.get(0).getUsuario().getLocale(), "skills.name");
				String edad = Util.getTexto(jugadores.get(0).getUsuario().getLocale(), "skills.age");
				String posicion = Util.getTexto(jugadores.get(0).getUsuario().getLocale(), "common.position");
				String nivel = Util.getTexto(jugadores.get(0).getUsuario().getLocale(), "common.level");
				String semanas = Util.getTexto(jugadores.get(0).getUsuario().getLocale(), "common.weeks");
				
				String res = "[family=monospace]&nbsp;&nbsp;&nbsp; "
						+ nombre + StringUtils.rightPad("", (30 - nombre.length()) * 6, "&nbsp;") + " "
						+ edad + StringUtils.rightPad("", (4 - edad.length()) * 6, "&nbsp;") + " "
						+ posicion + StringUtils.rightPad("", (11 - posicion.length()) * 6, "&nbsp;") + " "
						+ nivel + StringUtils.rightPad("", (12 - nivel.length() + (jugadores.get(0).getUsuario().isNumeros() ? 5 : 0)) * 6, "&nbsp;") + " "
						+ semanas + "[/family]\n"
						+ "[family=monospace]" + StringUtils.rightPad("", 65 + semanas.length(), "-") + "[/family]\n";
		
				int i = 1;
				for (Jugador jug : jugadores) {
					Juvenil j = (Juvenil) jug;
					res += "[family=monospace]" + StringUtils.leftPad(i + "", 2, "0") + ". "
						+ "[b]" + StringUtils.rightPad(j.getNombre(), 30, ".") + "[/b] "
						+ StringUtils.leftPad(j.getEdad() + "", 2, "0") + ".. "
						+ StringUtils.rightPad(Util.getTexto(j.getUsuario().getLocale(), j.isJugador_campo() ? "players.outfield" : "players.gk"), 11, ".") + " "
						+ j.getHabilidad_bbcode(j.getNivel(), j.getOriginal() == null ? null : j.getOriginal().getNivel(), "", true) + " "
						+ StringUtils.leftPad(j.getSemanas() + "", 2, "0") + "[/family]\n";
					i++;
				}
	
				return res;
			} else {
				String res = "[family=monospace][color=transparent]...[/color] Name[color=transparent]..........................[/color] Age Dem[/family]\n"
					+ "[family=monospace]------------------------------------------[/family]\n";
	
				int i = 1;
				for (Jugador j : jugadores) {
					res += "[color=" + j.getColor_demarcacion() + "][family=monospace]" + StringUtils.leftPad(i + "", 2, "0") + ". "
						+ "[pid=" + j.getPid() + "]" + StringUtils.rightPad(j.getNombre(), 30, ".") + "[/pid] "
						+ StringUtils.leftPad(j.getEdad() + "", 2, "0") + " &nbsp;"
						+ (j.getDemarcacion() == null ? "" : j.getDemarcacion().name()) + "[/family][/color]\n";
					i++;
				}
	
				return res;
			}
		} else {
			return "";
		}
	}

	public static void mandar_skmail(WebClient navegador, String asunto, String mensaje, Jugador j) {
		System.out.println("Enviabdo skmail a " + j.getLogin_duenyo() + " (" + j.getNombre() + ")...");

		asunto = asunto.replaceAll("%pid", j.getPid()+"");
		asunto = asunto.replaceAll("%player", j.getNombre());
		asunto = asunto.replaceAll("%user", j.getLogin_duenyo());

		mensaje = mensaje.replaceAll("%pid", j.getPid()+"");
		mensaje = mensaje.replaceAll("%player", j.getNombre());
		mensaje = mensaje.replaceAll("%user", j.getLogin_duenyo());
		
		try {
//			HtmlPage pagina = navegador.getPage(AsistenteBO.SOKKER_URL + "/player/PID/" + j.getPid());
//			HtmlPage pagina = navegador.getPage(AsistenteBO.SOKKER_URL + "/mailbox");

//			HtmlForm form = pagina.getFormByName("replyForm");
//			form.getInputByName("send_to").setValueAttribute(j.getLogin_duenyo());
//			form.getInputByName("title").setValueAttribute(asunto);
//			form.getInputByName("text").setTextContent(mensaje);
//			HtmlButton botonFormulario = form.getFirstByXPath("//button[@type='submit']");
			
			StringWebResponse response = new StringWebResponse(getFormSKMail(), new URL("file:///."));
			HtmlPage form = HTMLParser.parseHtml(response, navegador.getCurrentWindow());
			((HtmlInput)form.getElementByName("send_to")).setValueAttribute(j.getLogin_duenyo());
			((HtmlInput)form.getElementByName("title")).setValueAttribute(asunto);
			((HtmlTextArea)form.getElementByName("text")).setTextContent(mensaje);
			
			HtmlButton botonFormulario = form.getForms().get(0).getFirstByXPath("//button[@type='submit']");
			HtmlPage p = botonFormulario.click();
System.out.println(p.asXml());

		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	public static void enviar_backups() {
		File asistenteDir = new File(SystemUtil.getVar(SystemUtil.PATH));
		File factorxDatabase = SqlitePersistence.getFactorxDatabaseFile();
		if (factorxDatabase == null) throw new IllegalStateException("Factor X SQLite no está inicializado");
		enviar_backup_independiente(asistenteDir, "asistente-backup", "Sokker Asistente BACKUP");
		enviar_backup_independiente(factorxDatabase.getParentFile(), "factorx-backup", "Sokker Factor X BACKUP");
	}

	private static void enviar_backup_independiente(File directory, String prefix, String subject) {
		List<File> parts;
		try {
			parts = SqliteBackupService.listParts(directory, prefix);
			if (parts.isEmpty()) {
				System.out.println("No hay fragmentos pendientes para " + prefix);
				return;
			}
			for (int i = 0; i < parts.size(); i++) {
				File part = parts.get(i);
				if (part.length() > SqliteBackupService.MAX_EMAIL_PART_BYTES) {
					throw new IOException("El fragmento supera 10 MB: " + part);
				}
				HashMap<String, byte[]> attachment = new HashMap<String, byte[]>();
				attachment.put(part.getName(), FileUtil.leerFichero(part.getAbsolutePath()));
				EmailSenderService.sendEmail("tejedor@gmail.com",
						subject + " " + Util.dateToString(new Date()) + " (" + (i + 1) + "/" + parts.size() + ")", "", attachment);
				System.out.println("Enviado backup " + part.getName());
			}
			// Each database is acknowledged and cleaned independently.
			for (File part : parts) {
				if (!part.delete() && part.exists()) throw new IOException("No se pudo borrar el fragmento enviado: " + part);
			}
		} catch (Exception e) {
			e.printStackTrace();
			try {
				SERVLET_ASISTENTE._log_linea("_ENVIAR_BACKUPS", prefix + ": " + e.getMessage() + " " + e.toString());
			} catch (IOException logError) {
				logError.printStackTrace();
			}
		}
	}

    public static void tareas_NTs(WebClient navegador, int jornada_actual) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
    	Set<Integer> selecciones = AsistenteBO.buscar_selecciones();
	
		Calendar c = Calendar.getInstance();
		c.add(Calendar.MONTH, -4);
		Date fecha_comprobacion = c.getTime();

		for (int tid : selecciones) {
System.out.println("Limpiando selección " + tid);
			
			// Leemos todos los jugadores del país
			List<Jugador> jugadores = AsistenteBO.leer_jugadores(tid, null, false, null/*usuario*/);
			List<Jugador> jugadores_u21 = AsistenteBO.leer_jugadores(tid + 400, null, false, null/*usuario*/);
			List<Jugador> jugadores_historico = AsistenteBO.leer_jugadores(tid, null, true, null/*usuario*/);
			List<Jugador> jugadores_historico_u21 = AsistenteBO.leer_jugadores(tid + 400, null, true, null/*usuario*/);

			// Movemos los U21 mayores de 21 a la NT
			for (Jugador j : jugadores_u21.toArray(new Jugador[jugadores_u21.size()])) {
				if (j.getEdad() > 21) {
					jugadores_u21.remove(j);
					jugadores.add(j);
				}
			}

			// Y los del histórico
			for (Jugador j : jugadores_historico_u21.toArray(new Jugador[jugadores_historico_u21.size()])) {
				if (j.getEdad() > 21) {
					jugadores_historico_u21.remove(j);
					jugadores_historico.add(j);
				}
			}

			// Comprobamos que los jugadores del histórico no actualizados en los últimos meses aún existan
			for (Jugador j : jugadores_historico_u21.toArray(new Jugador[jugadores_historico_u21.size()])) {
				if (j.getFecha().before(fecha_comprobacion)) {
					if (!AsistenteBO.existe_jugador(j.getPid(), navegador)) {
						jugadores_historico_u21.remove(j);
					}
				}
			}
			for (Jugador j : jugadores_historico.toArray(new Jugador[jugadores_historico.size()])) {
//								if (j.getPid() == 34322411) {
//									System.out.println(j.getNombre() + " " + j.getPid() + " " + j.getFecha());
//								}
				if (j.getFecha().before(fecha_comprobacion)) {
					if (!AsistenteBO.existe_jugador(j.getPid(), navegador)) {
						jugadores_historico.remove(j);
					}
				}
			}
			
			// Grabamos todo
			AsistenteBO.grabar_jugadores(jugadores, tid, jornada_actual, false);
			AsistenteBO.grabar_jugadores(jugadores_u21, tid + NtdbBO.DIF_NT_U21, jornada_actual, false);
			AsistenteBO.grabar_jugadores(jugadores_historico, tid, jornada_actual, true);
			AsistenteBO.grabar_jugadores(jugadores_historico_u21, tid + NtdbBO.DIF_NT_U21, jornada_actual, true);
		}
    }
	
	/**
	 * Genera una instantánea consistente de cada base de datos y la divide en
	 * fragmentos inferiores a 10 MB. Los fragmentos permanecen junto a su BD
	 * hasta que todos los correos se hayan enviado correctamente.
	 */
	public static void crear_backups() {
		System.out.print("Creando backups...");
		crear_backup_independiente(SqlitePersistence.getAsistenteDatabaseFile(), "asistente-backup");
		crear_backup_independiente(SqlitePersistence.getFactorxDatabaseFile(), "factorx-backup");
		System.out.println("OK");
	}

	private static void crear_backup_independiente(File database, String prefix) {
		try {
			if (database == null) throw new IOException("SQLite no está inicializado para " + prefix);
			SqliteBackupService.createParts(database, database.getParentFile(), prefix);
		} catch (Exception e) {
			e.printStackTrace();
			try {
				SERVLET_ASISTENTE._log_linea("_CREAR_BACKUPS", prefix + ": " + e.getMessage() + " " + e.toString());
			} catch (IOException logError) {
				logError.printStackTrace();
			}
		}
	}

	public static int getJornadaMod(int jornada) {
		// NOTA: a partir de la jornada 976 las temporadas pasan a ser de 13 semanas
		return jornada < JORNADA_NUEVO_SISTEMA_LIGAS ? jornada % 16 : (jornada - JORNADA_NUEVO_SISTEMA_LIGAS) % JORNADAS_TEMPORADA;
	}

	/**
	 * 
	 * @param request
	 * @param pid
	 * @param historico Buscar en el hist�rico de juveniles
	 * @return
	 */
	public static Jugador buscar_jugador(HttpServletRequest request, int pid, boolean historico, boolean juveniles) {
		Usuario usuario = (Usuario)request.getSession().getAttribute("usuario");

		List<? extends Jugador> jugadores;
		if (juveniles) {
			jugadores = AsistenteBO.leer_juveniles(usuario.getDef_tid(), historico, usuario);
		} else {
			jugadores = AsistenteBO.leer_jugadores(usuario.getDef_tid(), usuario.getDef_equipo(), historico, usuario);
		}

		for (Jugador j : jugadores) {
			if (j.getPid() == pid) {
				return j;
			}
		}
		
		return null;
	}

	public static void actualizacion_automatica() {
System.out.print("Actualizaciones automáticas...");
		try {
			Integer[] jornada_actual = new Integer[1];
			Integer[] ajuste_edad = new Integer[1];
			new Navegador(true, null) {
				@Override
				protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
					jornada_actual[0] = obtener_jornada(navegador);
					ajuste_edad[0] = getAjuste_edad();
				}
			};

			// Ignoramos a los usuarios que no han logeado en los �ltimos 120 d�as
			List<Usuario> usuarios = UsuarioBO.leer_ultimos_usuarios(120);
			
			for (Usuario usuario : usuarios) {
				// Si la opción está marcada y el equipo no se ha actualizado durante la semana...
				if (usuario.getActualizacion_automatica() != null && !jornada_actual[0].equals(usuario.getJornada())) {
					try {
						new Navegador(true, usuario.getLogin_sokker(), usuario.getActualizacion_automatica(), null) {
							@Override
							protected void execute(WebClient navegadorXML) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
								// Me guardo la fecha de modificación para restaurarla después de la actualización
								long lastModified = UsuarioBO.obtener_ultima_actualizacion(usuario.getLogin());

								new Navegador(false, usuario.getLogin_sokker(), usuario.getActualizacion_automatica(), null) {
									@Override
									protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException, ParseException {
										SERVLET_ASISTENTE._log_linea(usuario.getLogin(), "Actualización automática");
										actualizar_equipo(usuario, jornada_actual[0], ajuste_edad[0], false, navegadorXML, navegador);
										UsuarioBO.restaurar_ultima_actualizacion(usuario.getLogin(), lastModified);
									}
								};
							}
						};
					} catch (FailingHttpStatusCodeException | IOException | ParseException e) {
						e.printStackTrace();
						SERVLET_ASISTENTE._log_linea(usuario.getLogin(), "Error en actualización automática: " + e);
						SERVLET_ASISTENTE._log_linea("_CONTEXT_LISTENER", "Error en actualización automática: " + usuario.getLogin() + " -> " + e);
						if (e instanceof LoginException) {
							// Si falla el login quitamos la actualización automática del usuario y relanzamos la excepción para que no continúe con el resto de usuarios
							usuario.setActualizacion_automatica(null);
							UsuarioBO.grabar_usuario(usuario);
							throw e;
						}
					}
				}
			}
		} catch (FailingHttpStatusCodeException | LoginException | IOException | ParseException e) {
			e.printStackTrace();
			try {
				SERVLET_ASISTENTE._log_linea("_CONTEXT_LISTENER", "Error en actualización automática: " + e);
			} catch (IOException e1) {
				e1.printStackTrace();
				throw new RuntimeException(e1);
			}
		}
System.out.println("OK");
	}


	// Métodos de negocio restaurados desde la versión previa a la migración SQLite.
	
	
	public static void enviar_skmail(WebClient navegador, String destinatario, String asunto, String texto) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		try {
			StringWebResponse response = new StringWebResponse(getFormSkmail(destinatario, asunto, texto), new URL("file:///."));
			HtmlPage form = HTMLParser.parseHtml(response, navegador.getCurrentWindow());

			HtmlSubmitInput botonFormulario = form.getFormByName("form").getFirstByXPath("//input[@type='submit']");
			HtmlPage p = botonFormulario.click();
//System.out.println(p.asXml());

		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	

	private static String getFormSkmail(String destinatario, String asunto, String texto) {
		return "<form name='form' action='" + AsistenteBO.SOKKER_URL + "/mailbox/sent.php' method='post'>"
					+ "<input type='hidden' name='typeto' value='login'/>"
					+ "<input type='text' name='send_to' value='" + destinatario + "'/>"
					+ "<input type='hidden' name='mailtype' value='sokker'/>"
					+ "<input type='text' name='title' id='title' value='" + asunto + "' />"
					+ "<textarea name='text'>" + texto + "</textarea>"
					+ "<input type='submit' />"
				+ "</form>";
	}

	

	public static void calcular_juveniles(List<Juvenil> juveniles) {
		for (Juvenil j : juveniles) {
			j.calcular_niveles();
		}
	}

	
    public static double[] calcRectaRegresionYsobreX(int[] lasX, int[] lasY) {
        double[] retVal = new double[3];
        double mediaX = calcMedia(lasX);
        double mediaY = calcMedia(lasY);
        double varianzaX = (calcMediaDeLosCuadrados(lasX) - Math.pow(mediaX, 2));
        double varianzaY = (calcMediaDeLosCuadrados(lasY) - Math.pow(mediaY, 2));
        double covarianza = calcMediaDeLosProductos(lasX, lasY) - (mediaX * mediaY);
        double diviCovaX = covarianza / varianzaX;

        retVal[0] = diviCovaX;                     
        // aqui devuelve la pendiente de la recta
        retVal[1] = -(diviCovaX * mediaX) + mediaY;   
        // aqui devuelve el parametro independiente
        if ((Math.sqrt(varianzaX) * Math.sqrt(varianzaY))==0){
            retVal[2]=1;
        } else {
            retVal[2] = covarianza / (Math.sqrt(varianzaX) * Math.sqrt(varianzaY)); // esto es la correlacion r
        }
        return retVal;
    }

	
    public static double[] calcRectaRegresionXsobreY(int[] lasX, int[] lasY) {
        double[] retVal = new double[3];
        double mediaX = calcMedia(lasX);
        double mediaY = calcMedia(lasY);
        double varianzaX = (calcMediaDeLosCuadrados(lasX) - Math.pow(mediaX, 2));
        double varianzaY = (calcMediaDeLosCuadrados(lasY) - Math.pow(mediaY, 2));
        double covarianza = calcMediaDeLosProductos(lasX, lasY) - (mediaX * mediaY);
        double diviCovaY = covarianza / varianzaY;

        retVal[0] = diviCovaY;                     
        // aqui devuelve la pendiente de la recta
        retVal[1] = -(diviCovaY * mediaY) + mediaX;   
        // aqui devuelve el parametro independiente
        retVal[2] = covarianza / (Math.sqrt(varianzaX) * Math.sqrt(varianzaY)); // esta es la correlacion r
        return retVal;
    }

	

    public static double calcMedia(int[] valores) {
        double retVal = 0;
        for (int i = 0; i < valores.length; i++) {
            retVal += valores[i];
        }
        return retVal / valores.length;
    }

	

    public static double calcMediaDeLosCuadrados(int[] valores) {
        double retVal = 0;
        for (int i = 0; i < valores.length; i++) {
            retVal += Math.pow(valores[i], 2);
        }
        return retVal / valores.length;
    }

	

    public static double calcMediaDeLosProductos(int[] valores1, int[] valores2) {
        double retVal = 0;
        for (int i = 0; i < valores1.length; i++) {
            retVal += valores1[i] * valores2[i];
        }
        return retVal / valores1.length;
    }

	
    public static float[] regresion_lineal(List<Juvenil> juveniles) {
    	int cantidad = juveniles.size();
    	int x = 0;
    	int y = 0;
    	int xy = 0;
    	int xx = 0;
    	
    	for (int i = 0; i < cantidad; i++) {
    		int x_ = juveniles.get(i).getJornada() - juveniles.get(i).getPrimera_jornada();
    		x += x_;
			y += Math.abs(juveniles.get(i).getNivel());
			xy += x_ * Math.abs(juveniles.get(i).getNivel());
			xx += x_ * x_;
    	}
    	
    	float b = ((cantidad * xy) - (x * y)) / (float)((cantidad * xx) - (x * x));
    	float a = (y - (b * x)) / (float)cantidad;

    	return new float[] {b, a};
    }

	

	public static List<Jugador> filtrar_demarcacion(List<Jugador> jugadores, DEMARCACION_ASISTENTE demarcacion) {
		List<Jugador> lista = new ArrayList<Jugador>();

		for (Jugador j : jugadores) {
			if (j.getDemarcacion() == demarcacion) {
				lista.add(j);
			}
		}

		return lista;
	}

	

	public static Usuario obtener_usuario_seleccion(int tid) {
		String[] archivos = UsuarioBO.obtener_usuarios();
		for (String login : archivos) {
			Usuario usuario = UsuarioBO.leer_usuario(login.split(".properties")[0].substring(1), false);
			if (usuario != null && new Integer(tid).equals(usuario.getTid_nt())) {
				return usuario;
			}
		}
		return null;
	}

	
	
	
	public static void actualizar_seleccionadores(WebClient navegador) throws IOException {
		List<Pais> paises = Pais.obtener_paises(navegador);
		
		Map<String, Integer> seleccion_usuario = new HashMap<String, Integer>();
		Map<Integer, String> nombre_seleccion = new HashMap<Integer, String>();

		// 1. Buscamos los usuarios de cada selección
		
		// Hacemos dos pasadas, para U21 y NT
		for (int i = 0; i <= 400; i += 400) {
			for (Pais pais : paises) {
				int teamID = pais.getId() + i;
				
				try {
					XmlPage pagina = navegador.getPage(AsistenteBO.SOKKER_URL + "/xml/team-" + teamID + ".xml");
					String nombre = ((DomText) pagina.getFirstByXPath("//teamdata/team/name/text()")).asText();
					String login = ((DomText) pagina.getFirstByXPath("//teamdata/user/login/text()")).asText();
					seleccion_usuario.put(login.toLowerCase(), teamID);
					nombre_seleccion.put(teamID, nombre);
	
					//System.out.println(login + " -> " + nombre + " (" + teamID + ")");
				} catch (Exception e) {
					System.out.println("Error al acceder a " + AsistenteBO.SOKKER_URL + "/xml/team-" + teamID + ".xml");
					e.printStackTrace();
				}
			}
		}
		
		// 2. Actualizamos la selección de cada usuario
		
		String[] archivos = UsuarioBO.obtener_usuarios();
		for (String login : archivos) {
			Usuario usuario = UsuarioBO.leer_usuario(login.split(".properties")[0].substring(1), false);
			if (usuario != null) {
				Integer seleccion = seleccion_usuario.get(usuario.getLogin_sokker().toLowerCase());

				// Si este usuario no es el seleccionador actual, conservamos su
				// tid_nt y actualizamos los datos del mismo equipo. Puede haber
				// varios usuarios del asistente apuntando a la misma selección.
				if (seleccion == null && usuario.getTid_nt() != null && nombre_seleccion.containsKey(usuario.getTid_nt())) {
					seleccion = usuario.getTid_nt();
				}

				if (usuario.getTid_nt() == null && seleccion != null || usuario.getTid_nt() != null && !usuario.getTid_nt().equals(seleccion)) {
					usuario.setTid_nt(seleccion);
					usuario.setEquipo_nt(seleccion == null ? null : nombre_seleccion.get(seleccion));
					usuario.setDef_tid(usuario.getTid());
					UsuarioBO.grabar_usuario(usuario);

					System.out.println("Cambio: " + usuario.getLogin_sokker() + " -> " + usuario.getEquipo_nt());
				}
			}
		}
	}


	
	
	public static void leer_entrenadores(Usuario usuario, int jornada_anterior, WebClient navegador) {
		if (usuario.getDef_tid() > NtdbBO.MAX_ID_SELECCION) {
			try {
				XmlPage pagina = Navegador.getXmlPage(navegador, AsistenteBO.SOKKER_URL + "/xml/trainers.xml");
				List<Map<String, String>> entrenadores = SokkerLegacyXmlParser.parseElements(
						pagina.getWebResponse().getContentAsString(), "trainer");
				
				List<BigDecimal> nivel_asistentes = new ArrayList<>();
				
				for (Map<String, String> entrenador : entrenadores) {
					int job = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "job").trim());
					if (job < 1 || job > TIPO_ENTRENADOR.values().length) {
						throw new IOException("Tipo de entrenador desconocido: " + job);
					}
					TIPO_ENTRENADOR tipo = TIPO_ENTRENADOR.values()[job - 1];
					int condicion = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillStamina").trim());
					int rapidez = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillPace").trim());
					int tecnica = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillTechnique").trim());
					int pases = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillPassing").trim());
					int porteria = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillKeeper").trim());
					int defensa = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillDefending").trim());
					int creacion = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillPlaymaking").trim());
					int anotacion = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillScoring").trim());
					int media = Integer.valueOf(SokkerLegacyXmlParser.required(entrenador, "skillCoach").trim());
					
					Jugador j = new Jugador(new Integer[] { condicion, rapidez, tecnica, pases, porteria, defensa, creacion, anotacion, media });
					
					switch (tipo) {
						case PRINCIPAL:
							usuario.getEntrenador_principal().put(usuario.getDef_jornada(), j);
							break;
						case ASISTENTE:
							nivel_asistentes.add(j.getNivel_entrenador());
							break;
						case JUVENILES:
							usuario.getNivel_juveniles().put(usuario.getDef_jornada(), j.getNivel_entrenador());
							break;
						case OTRO:
					}
				}
				
				usuario.getNivel_asistentes().put(usuario.getDef_jornada(), nivel_asistentes.size() == 0 ? BigDecimal.ZERO : Util.sumar_bd(nivel_asistentes).divide(new BigDecimal(3), MathContext.DECIMAL32));
				
				// Actualizamos las jornadas anteriores desde la �ltima actualizaci�n si no estaban establecidas
				for (int i = jornada_anterior; i < usuario.getDef_jornada(); i++) {
					if (usuario.getEntrenador_principal().get(i) == null) {
						usuario.getEntrenador_principal().put(i, usuario.getEntrenador_principal().get(usuario.getDef_jornada()));
						usuario.getNivel_asistentes().put(i, usuario.getNivel_asistentes().get(usuario.getDef_jornada()));
						usuario.getNivel_juveniles().put(i, usuario.getNivel_juveniles().get(usuario.getDef_jornada()));
					}
				}
			} catch (Exception e) {
				throw new RuntimeException("Error al leer entrenadores", e);
			}
		}
	}
}

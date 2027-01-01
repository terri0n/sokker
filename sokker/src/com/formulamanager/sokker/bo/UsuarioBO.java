package com.formulamanager.sokker.bo;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.Properties;

import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Jugador.DEMARCACION;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.UserDAO;
import com.formulamanager.sokker.persistence.TrainerHistoryRepair;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.UserScoutDAO;

public class UsuarioBO {
	public static final String ACCOUNT_DELETION_REQUESTED_AT = "account_deletion_requested_at";
	public static final String FORMER_CLUB_SHARING_PROPERTY = "training.former_club_sharing";
	public static final String COMPACT_TABLES_PROPERTY = "ui.compact_tables";
	private static final String TRAINER_HISTORY_REPAIR_PROPERTY = "training.trainer_history_level_repair_v1";

	private static UserDAO user_dao() throws IOException {
		File database = SqlitePersistence.getAsistenteDatabaseFile();
		if (database == null) throw new IOException("SQLite Asistente database is not initialized");
		return new UserDAO(new SqliteDatabase(database, true));
	}

	private static UserDAO.UserRecord load_user_record(String login) throws IOException {
		try {
			return user_dao().load(login);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error leyendo usuario " + login + " desde SQLite", e);
		}
	}

	/**
	 * Refreshes the one revocable preference used by the transfer training
	 * authorization gate. This avoids keeping stale consent in long-lived
	 * HTTP sessions without loading the full account and training history.
	 *
	 * @return true when the persisted preference was read; operational failures
	 *         are propagated instead of being treated as a denial with a partial result.
	 */
	public static boolean refrescar_preferencia_compartir_entrenamiento(Usuario usuario) {
		if (usuario == null) return false;
		if (usuario.getLogin() == null) {
			// Transient/test accounts have no persisted consent and therefore
			// cannot participate in former-club sharing.
			usuario.setCompartir_entrenamiento_traspasados(false);
			return false;
		}
		try {
			String value = user_dao().loadExtensionProperty(usuario.getLogin(), FORMER_CLUB_SHARING_PROPERTY);
			usuario.setCompartir_entrenamiento_traspasados(Boolean.parseBoolean(value));
			return true;
		} catch (Exception e) {
			// A database failure is not equivalent to a user revoking consent:
			// abort the history read so the caller can report the operational error.
			throw new IllegalStateException("No se pudo verificar el consentimiento para compartir entrenamiento de "
					+ usuario.getLogin(), e);
		}
	}

	private static void save_user_record(String login, String serialized, String notes, Long deletion,
			java.util.Map<Integer, String> training, Properties extensions) throws IOException {
		try {
			user_dao().save(login, serialized, notes, deletion, training, extensions);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error guardando usuario " + login + " en SQLite", e);
		}
	}

	public static synchronized void solicitar_borrado(String login, long timestamp) throws IOException {
		try {
			if (!user_dao().requestDeletion(login, timestamp))
				throw new IOException("Usuario no encontrado: " + login);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error registrando la solicitud de borrado para " + login, e);
		}
	}

	public static Long obtener_fecha_solicitud_borrado(String login) {
		try {
			return user_dao().loadDeletionRequestedAt(login);
		} catch (IOException | java.sql.SQLException e) {
			throw new IllegalStateException("Error leyendo solicitud de borrado para " + login, e);
		}
	}

		/**
	 * Returns persisted Asistente accounts for a Sokker club, newest account first.
	 */
	public static List<String> obtener_logins_por_tid(int tid) throws IOException {
		try {
			Map<Integer, List<String>> accounts = user_dao().loadAccountLoginsByClubTids(
					Collections.singleton(Integer.valueOf(tid)));
			List<String> logins = accounts.get(Integer.valueOf(tid));
			return logins == null ? Collections.<String>emptyList() : logins;
		} catch (java.sql.SQLException e) {
			throw new IOException("Error buscando cuentas del equipo " + tid, e);
		}
	}

	/**
	 * Changes only the login key of an existing account. All account data and
	 * relations remain attached to the same user_id.
	 */
	public static void renombrar_cuenta(String oldLogin, String newLogin, int tid,
			long expectedUpdatedAt) throws IOException {
		try {
			user_dao().renameAccountLogin(oldLogin, newLogin, tid, expectedUpdatedAt);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error renaming account " + oldLogin + " to " + newLogin, e);
		}
	}

	public static long obtener_ultima_actualizacion(String login) {
		try {
			UserDAO.UserRecord record = load_user_record(login);
			return record == null ? 0L : record.getUpdatedAt();
		} catch (IOException e) {
			throw new IllegalStateException("Error leyendo la última actividad de " + login, e);
		}
	}

	public static void restaurar_ultima_actualizacion(String login, long timestamp) throws IOException {
		try {
			user_dao().setUpdatedAt(login, timestamp);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error restaurando la última actividad de " + login, e);
		}
	}

	public static List<UserDAO.AdminUserSummary> obtener_resumenes_usuarios() {
		try {
			return user_dao().listAdminUserSummaries();
		} catch (Exception e) {
			throw new IllegalStateException("Error leyendo resumen de usuarios desde SQLite", e);
		}
	}

	public static List<String> obtener_usuarios_con_borrado_solicitado() {
		return obtener_usuarios_con_borrado_solicitado(obtener_resumenes_usuarios());
	}

	/**
	 * Obtains pending deletion logins from an already loaded admin summary,
	 * avoiding a second database query when the caller also needs the full list.
	 */
	public static List<String> obtener_usuarios_con_borrado_solicitado(
			List<UserDAO.AdminUserSummary> resumenes) {
		List<UserDAO.AdminUserSummary> pendientes = new ArrayList<UserDAO.AdminUserSummary>();
		for (UserDAO.AdminUserSummary resumen : resumenes) {
			if (resumen.getDeletionRequestedAt() != null) pendientes.add(resumen);
		}
		Collections.sort(pendientes, new Comparator<UserDAO.AdminUserSummary>() {
			@Override
			public int compare(UserDAO.AdminUserSummary a, UserDAO.AdminUserSummary b) {
				int fecha = a.getDeletionRequestedAt().compareTo(b.getDeletionRequestedAt());
				return fecha != 0 ? fecha : a.getLogin().compareToIgnoreCase(b.getLogin());
			}
		});
		List<String> usuarios = new ArrayList<String>();
		for (UserDAO.AdminUserSummary pendiente : pendientes) usuarios.add(pendiente.getLogin());
		return usuarios;
	}

	public static Usuario leer_usuario (String login, boolean leer_scouts) {
		try {
			UserDAO.UserRecord record = load_user_record(login);
			if (record == null) return null;
			Usuario usuario = new Usuario(record.getAccountFields());
			usuario.setNotas(record.getNotes());
			usuario.setUsuario_principal(record.getParentLogin());
			usuario.setCompartir_entrenamiento_traspasados(Boolean.parseBoolean(
				record.getExtensions().getProperty(FORMER_CLUB_SHARING_PROPERTY, "false")));
			usuario.setCompact_tables(Boolean.parseBoolean(record.getExtensions().getProperty(COMPACT_TABLES_PROPERTY, "false")));

			for (Entry<Integer, com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData> e
					: record.getTrainingRounds().entrySet()) {
				int jornada = e.getKey().intValue();
				com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData round = e.getValue();
				if (round.getFormatVersion() == 0) {
					if (Util.nnvl(round.getTraining(0)) != null)
						usuario.getTipo_entrenamiento(0).put(jornada, TIPO_ENTRENAMIENTO.valueOf(round.getTraining(0)));
					if (Util.nnvl(round.getDemarcation()) != null)
						usuario.getDemarcacion().put(jornada, DEMARCACION.valueOf(round.getDemarcation()));
				} else {
					for (int i = 0; i < 4; i++) {
						String tipo = round.getTraining(i);
						if (Util.nnvl(tipo) != null)
							usuario.getTipo_entrenamiento(i).put(jornada, TIPO_ENTRENAMIENTO.valueOf(tipo));
					}
				}
				Integer[] coachSkills = round.getCoachSkills();
				boolean hasCoach = false;
				for (Integer skill : coachSkills) if (skill != null) { hasCoach = true; break; }
				if (hasCoach) {
					usuario.getEntrenador_principal().put(jornada, new Jugador(coachSkills));
				} else if (Util.nnvl(round.getCoachPayloadFallback()) != null) {
					// Preserve the old failure/compatibility behavior for malformed coach payloads.
					usuario.getEntrenador_principal().put(jornada, new Jugador(round.getCoachPayloadFallback()));
				}
				if (Util.nnvl(round.getAssistantLevel()) != null)
					usuario.getNivel_asistentes().put(jornada, Util.stringToBigDecimal(round.getAssistantLevel()));
				if (Util.nnvl(round.getJuniorLevel()) != null)
					usuario.getNivel_juveniles().put(jornada, Util.stringToBigDecimal(round.getJuniorLevel()));
			}
			if (leer_scouts) cargar_scouts(usuario);
			return usuario;
		} catch (IOException ex) {
			try { SERVLET_ASISTENTE.log_exception("Error reading user " + login, ex); }
			catch (IOException logError) { logError.printStackTrace(); }
			throw new IllegalStateException("Error al leer usuario " + login, ex);
		}
	}

	/**
	 * Carga la relación de scouts de un usuario. Es independiente de la lectura
	 * de sus datos básicos para poder diferir este trabajo hasta que sea necesario.
	 */
	public static void cargar_scouts(Usuario usuario) throws IOException {
		cargar_scouts(usuario, false);
	}

	/**
	 * Refresca las relaciones en los puntos de entrada de la interfaz. Las
	 * relaciones y el tid_nt del seleccionador pueden cambiar mientras la
	 * sesión del scout sigue abierta.
	 */
	public static void recargar_scouts(Usuario usuario) throws IOException {
		cargar_scouts(usuario, true);
	}

	private static void cargar_scouts(Usuario usuario, boolean refresh) throws IOException {
		if (usuario == null || (!refresh && usuario.isScouts_cargados())) {
			return;
		}

		synchronized (usuario) {
			if (!refresh && usuario.isScouts_cargados()) {
				return;
			}

            UserScoutDAO scouts = UserScoutDAO.forApplication();
            try {
                usuario.setScouts(scouts.loadOutgoing(usuario.getLogin()));
                usuario.getScout_de().clear();
                for (String ownerLogin : scouts.loadOwners(usuario.getLogin())) {
                    Usuario owner = UsuarioBO.leer_usuario(ownerLogin, false);
                    if (owner != null && owner.getTid_nt() != null) {
                        usuario.getScout_de().put(ownerLogin, owner);
                    }
                }

                // A national-team context is valid only while the account is
                // the current coach or has an active scout owner for that team.
                Integer selectedTeam = usuario.getDef_tid();
                if (selectedTeam != null && selectedTeam.intValue() <= NtdbBO.MAX_ID_SELECCION) {
                    boolean authorized = selectedTeam.equals(usuario.getTid_nt());
                    if (!authorized) {
                        for (Usuario owner : usuario.getScout_de().values()) {
                            if (selectedTeam.equals(owner.getTid_nt())) {
                                authorized = true;
                                break;
                            }
                        }
                    }
                    if (!authorized) {
                        usuario.setDef_tid(usuario.getTid());
                        grabar_usuario(usuario);
                    }
                }
            } catch (java.sql.SQLException e) {
                throw new IOException("Error leyendo las relaciones de scouts de " + usuario.getLogin(), e);
            }
			// Una lista vacía también es un resultado válido: no se relee en cada cambio.
			usuario.setScouts_cargados(true);
		}
	}

	public static UserDAO.SaveData preparar_guardado(Usuario usuario) throws IOException {
		return preparar_guardado(usuario, false, -1);
	}

	/**
	 * Builds the atomic user update and, when explicitly requested by a same-round
	 * team refresh, repairs the immediately preceding historical trainer round
	 * once per account. The live round is intentionally not adjusted: it has just
	 * been refreshed from Sokker's current trainer API.
	 */
	public static UserDAO.SaveData preparar_guardado(Usuario usuario, boolean repairTrainerHistory,
			int currentRound) throws IOException {
		String login = usuario.getLogin();
		UserDAO.UserRecord previous = load_user_record(login);
		List<String> accountFields = new ArrayList<String>(usuario.serializar_campos());
		// Preserve future positional fields that this version of Usuario does not
		// understand. They are stored in the ordered account extension relation,
		// not in user_property_extension, and must survive an ordinary user save.
		if (previous != null) {
			List<String> previousFields = previous.getAccountFields();
			final int knownFieldCount = accountFields.size();
			if (previousFields.size() > knownFieldCount) {
				accountFields.addAll(previousFields.subList(knownFieldCount, previousFields.size()));
			}
		}

		Properties extensions = previous == null ? new Properties() : previous.getExtensions();
		extensions.setProperty(FORMER_CLUB_SHARING_PROPERTY,
				Boolean.toString(usuario.isCompartir_entrenamiento_traspasados()));
		extensions.setProperty(COMPACT_TABLES_PROPERTY, Boolean.toString(usuario.isCompact_tables()));
		boolean applyTrainerHistoryRepair = repairTrainerHistory && currentRound > 1
				&& (previous == null || !"1".equals(previous.getExtensions()
						.getProperty(TRAINER_HISTORY_REPAIR_PROPERTY)));
		if (applyTrainerHistoryRepair) {
			extensions.setProperty(TRAINER_HISTORY_REPAIR_PROPERTY, "1");
		}

		Map<Integer, com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData> previousRounds =
				previous == null ? Collections.<Integer, com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData>emptyMap()
						: previous.getTrainingRounds();
		Map<Integer, com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData> trainingRounds =
				new java.util.TreeMap<Integer, com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData>();

		// Preserve every week that contains any training-related data, not only
		// weeks with a selected training type.
		java.util.Set<Integer> jornadas = new java.util.TreeSet<Integer>();
		for (int i = 0; i < 4; i++) jornadas.addAll(usuario.getTipo_entrenamiento(i).keySet());
		jornadas.addAll(usuario.getDemarcacion().keySet());
		jornadas.addAll(usuario.getEntrenador_principal().keySet());
		jornadas.addAll(usuario.getNivel_asistentes().keySet());
		jornadas.addAll(usuario.getNivel_juveniles().keySet());
		// Keep rounds whose only content is an unknown extension or a future
		// field. Such rounds do not populate any current Usuario map.
		jornadas.addAll(previousRounds.keySet());

		for (Integer jornada : jornadas) {
			boolean legacyFormat = jornada.intValue() < AsistenteBO.JORNADA_NUEVO_ENTRENO;
			String[] types = new String[4];
			for (int i = 0; i < 4; i++) {
				TIPO_ENTRENAMIENTO type = usuario.getTipo_entrenamiento(i).get(jornada);
				types[i] = legacyFormat && i > 0 ? null : (type == null ? null : type.name());
			}
			com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData oldRound =
					previousRounds.get(jornada);
			String demarcation;
			if (legacyFormat) {
				DEMARCACION selected = usuario.getDemarcacion().get(jornada);
				demarcation = selected == null ? null : selected.name();
			} else {
				demarcation = oldRound == null ? null : oldRound.getDemarcation();
			}
			Jugador coach = usuario.getEntrenador_principal().get(jornada);
			Integer[] coachSkills = new Integer[8];
			if (coach != null) {
				coachSkills[0] = coach.getCondicion();
				coachSkills[1] = coach.getRapidez();
				coachSkills[2] = coach.getTecnica();
				coachSkills[3] = coach.getPases();
				coachSkills[4] = coach.getPorteria();
				coachSkills[5] = coach.getDefensa();
				coachSkills[6] = coach.getCreacion();
				coachSkills[7] = coach.getAnotacion();
			}
			String coachFallback = oldRound != null
					&& oldRound.getCoachPayloadFallback() != null
					&& Arrays.equals(oldRound.getCoachSkills(), coachSkills)
					? oldRound.getCoachPayloadFallback() : null;
			String overflow = oldRound == null ? null : oldRound.getTrainingTypeOverflow();
			List<String> unknown = oldRound == null ? Collections.<String>emptyList() : oldRound.getExtensions();
			java.math.BigDecimal assistant = usuario.getNivel_asistentes().get(jornada);
			java.math.BigDecimal junior = usuario.getNivel_juveniles().get(jornada);

			com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData roundData =
					com.formulamanager.sokker.persistence.UserTrainingRoundCodec.create(
							legacyFormat ? 0 : 1, 5, types, overflow, demarcation, coachSkills,
							coachFallback, assistant == null ? null : assistant.toString(),
							junior == null ? null : junior.toString(), unknown);
			if (applyTrainerHistoryRepair && jornada.intValue() == currentRound - 1) {
				roundData = TrainerHistoryRepair.increment(roundData);
			}
			trainingRounds.put(jornada, roundData);
		}

		String principalLogin = usuario.getUsuario_principal();
		if (principalLogin == null && previous != null) principalLogin = previous.getParentLogin();
		return UserDAO.SaveData.fromRelationalData(login, principalLogin, accountFields,
				Util.nvl(usuario.getNotas()), previous == null ? null : previous.getDeletionRequestedAt(),
				trainingRounds, extensions);
	}

	/**
	 * Refreshes only the trainer history maps from the committed SQLite record.
	 * Team refreshes can repair a detached RoundData snapshot; the session's
	 * Usuario must see those same values immediately after the transaction commits.
	 */
	public static synchronized void recargar_historial_entrenadores(Usuario usuario) throws IOException {
		if (usuario == null || usuario.getLogin() == null) return;
		UserDAO.UserRecord record = load_user_record(usuario.getLogin());
		if (record == null) throw new IOException("User not found while refreshing trainer history");

		Map<Integer, Jugador> coaches = new java.util.HashMap<Integer, Jugador>();
		Map<Integer, BigDecimal> assistants = new java.util.HashMap<Integer, BigDecimal>();
		Map<Integer, BigDecimal> juniors = new java.util.HashMap<Integer, BigDecimal>();
		for (Entry<Integer, com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData> entry
				: record.getTrainingRounds().entrySet()) {
			Integer round = entry.getKey();
			com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData data = entry.getValue();
			Integer[] skills = data.getCoachSkills();
			boolean hasCoach = false;
			for (Integer skill : skills) {
				if (skill != null) { hasCoach = true; break; }
			}
			if (hasCoach) {
				coaches.put(round, new Jugador(skills));
			} else if (Util.nnvl(data.getCoachPayloadFallback()) != null) {
				coaches.put(round, new Jugador(data.getCoachPayloadFallback()));
			}
			if (Util.nnvl(data.getAssistantLevel()) != null) {
				assistants.put(round, Util.stringToBigDecimal(data.getAssistantLevel()));
			}
			if (Util.nnvl(data.getJuniorLevel()) != null) {
				juniors.put(round, Util.stringToBigDecimal(data.getJuniorLevel()));
			}
		}

		usuario.getEntrenador_principal().clear();
		usuario.getEntrenador_principal().putAll(coaches);
		usuario.getNivel_asistentes().clear();
		usuario.getNivel_asistentes().putAll(assistants);
		usuario.getNivel_juveniles().clear();
		usuario.getNivel_juveniles().putAll(juniors);
	}

	public static synchronized void grabar_usuario(Usuario usuario) throws IOException {
		UserDAO.SaveData data = preparar_guardado(usuario);
		try {
			user_dao().save(data);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error guardando usuario " + data.getLogin() + " en SQLite", e);
		}
	}

	public static synchronized void borrar_usuario(String login) throws IOException {
		try {
			if (!user_dao().delete(login)) throw new IOException("Usuario no encontrado: " + login);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error borrando usuario " + login, e);
		}
	}

	public static String[] obtener_usuarios() {
		try {
			List<String> logins = user_dao().listLogins();
			List<String> files = new ArrayList<String>();
			for (String login : logins) files.add("_" + login + ".properties");
			return files.toArray(new String[files.size()]);
		} catch (Exception e) {
			throw new IllegalStateException("Error listando usuarios desde SQLite", e);
		}
	}

	public static int contar_usuarios() {
		try { return user_dao().count(); }
		catch (Exception e) { throw new IllegalStateException("Error contando usuarios desde SQLite", e); }
	}

	public static String[] obtener_ultimos_usuarios(int dias) {
		Calendar limite = Calendar.getInstance();
		limite.add(Calendar.DAY_OF_MONTH, -dias);
		try {
			List<String> logins = user_dao().listRecentLogins(limite.getTimeInMillis());
			List<String> files = new ArrayList<String>();
			for (String login : logins) files.add("_" + login + ".properties");
			return files.toArray(new String[files.size()]);
		} catch (Exception e) {
			throw new IllegalStateException("Error buscando usuarios recientes en SQLite", e);
		}
	}

	public static Map<Integer, Usuario> leer_usuarios_por_tid(Set<Integer> tids) throws IOException {
        Map<Integer, Usuario> resultado = new HashMap<Integer, Usuario>();
        if (tids == null || tids.isEmpty()) return resultado;

        Map<Integer, List<String>> logins;
        try {
            logins = user_dao().loadAccountLoginsByClubTids(tids);
        } catch (java.sql.SQLException e) {
            throw new IOException("Error buscando cuentas por TID de club", e);
        }

        for (Integer tid : tids) {
            if (tid == null || tid.intValue() <= 0) continue;
            List<String> coincidencias = logins.get(tid);
            if (coincidencias == null || coincidencias.isEmpty()) continue;

            // The DAO orders matching accounts by latest activity (login is
            // the deterministic tie-breaker). Multiple SA accounts for one
            // Sokker club are allowed; use the most recently updated owner.
            for (String login : coincidencias) {
                Usuario usuario = leer_usuario(login, false);
                if (usuario != null && usuario.getUsuario_principal() == null && tid.equals(usuario.getTid())) {
                    resultado.put(tid, usuario);
                    break;
                }
            }
        }
        return resultado;
    }

    public static List<Usuario> leer_usuarios() {
		String[] archivos = obtener_usuarios();
		List<Usuario> usuarios = new ArrayList<Usuario>();
		for (String archivo : archivos) {
			if (archivo.endsWith(".properties")) {
				Usuario usuario = leer_usuario(archivo.substring(1, archivo.length() - ".properties".length()), false);
				if (usuario != null) usuarios.add(usuario);
			}
		}
		return usuarios;
	}

	public static List<Usuario> leer_ultimos_usuarios(int dias) {
		String[] archivos = obtener_ultimos_usuarios(dias);
		List<Usuario> usuarios = new ArrayList<Usuario>();
		for (String archivo : archivos) {
			if (archivo.endsWith(".properties")) {
				Usuario usuario = leer_usuario(archivo.substring(1, archivo.length() - ".properties".length()), false);
				if (usuario != null) usuarios.add(usuario);
			}
		}
		return usuarios;
	}

	public static String[] obtener_backups(int tid) {
		File database = SqlitePersistence.getAsistenteDatabaseFile();
		if (database == null) throw new IllegalStateException("SQLite Asistente database is not initialized");
		try {
			List<String> paths = new TeamPlayerDAO(new SqliteDatabase(database, true)).listBackupFiles(tid);
			return paths.toArray(new String[paths.size()]);
		} catch (java.sql.SQLException e) {
			throw new IllegalStateException("Error listando backups del equipo " + tid, e);
		}
	}

	public static void main(String[] args) {
//		System.out.println("_texex_123.properties".matches("_texex_[0-9]+\\.properties"));
		System.out.println(Arrays.asList("Porteria-Defensa---*".split("-")));
	}
}
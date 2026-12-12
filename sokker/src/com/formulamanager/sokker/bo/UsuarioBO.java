package com.formulamanager.sokker.bo;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.UserScoutDAO;

public class UsuarioBO {
	public static final String ACCOUNT_DELETION_REQUESTED_AT = "account_deletion_requested_at";
	public static final String FORMER_CLUB_SHARING_PROPERTY = "training.former_club_sharing";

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
			UserDAO.UserRecord record = load_user_record(login);
			return record == null ? null : record.getDeletionRequestedAt();
		} catch (IOException e) {
			throw new IllegalStateException("Error leyendo solicitud de borrado para " + login, e);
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

	public static List<String> obtener_usuarios_con_borrado_solicitado() {
		String[] archivos = obtener_usuarios();
		final HashMap<String, Long> fechas = new HashMap<String, Long>();
		List<String> usuarios = new ArrayList<String>();

		for (String archivo : archivos) {
			if (archivo == null || !archivo.startsWith("_") || !archivo.endsWith(".properties")) {
				continue;
			}
			String login = archivo.substring(1, archivo.length() - ".properties".length());
			Long fecha = obtener_fecha_solicitud_borrado(login);
			if (fecha != null) {
				fechas.put(login, fecha);
				usuarios.add(login);
			}
		}

		Collections.sort(usuarios, new Comparator<String>() {
			@Override
			public int compare(String a, String b) {
				int fecha = fechas.get(a).compareTo(fechas.get(b));
				return fecha != 0 ? fecha : a.compareToIgnoreCase(b);
			}
		});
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
			try { SERVLET_ASISTENTE._log_linea(login, "Error al leer usuario: " + ex); }
			catch (IOException e) { e.printStackTrace(); }
			throw new IllegalStateException("Error al leer usuario " + login, ex);
		}
	}

	/**
	 * Carga la relación de scouts de un usuario. Es independiente de la lectura
	 * de sus datos básicos para poder diferir este trabajo hasta que sea necesario.
	 */
	public static void cargar_scouts(Usuario usuario) throws IOException {
		if (usuario == null || usuario.isScouts_cargados()) {
			return;
		}

		// Evita lecturas duplicadas de NTDB y publicar relaciones parciales
		// cuando una sesión recibe peticiones concurrentes.
		synchronized (usuario) {
			if (usuario.isScouts_cargados()) {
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
            } catch (java.sql.SQLException e) {
                throw new IOException("Error leyendo las relaciones de scouts de " + usuario.getLogin(), e);
            }
			// Una lista vacía también es un resultado válido: no se relee en cada cambio.
			usuario.setScouts_cargados(true);
		}
	}

	private static String conservar_valores_usuario_desconocidos(String anterior, String serializado) {
		if (anterior == null) {
			return serializado;
		}

		List<String> valores_anteriores = Arrays.asList(anterior.split(",", -1));
		List<String> valores_serializados = Arrays.asList(serializado.split(",", -1));
		int fin_anterior = valores_anteriores.indexOf("*");
		int fin_serializado = valores_serializados.indexOf("*");

		// Las versiones nuevas añaden los campos al final, antes del asterisco.
		// Si el fichero anterior no tiene más campos que el formato que conocemos, no hay nada que conservar.
		if (fin_anterior < 0 || fin_serializado < 0 || fin_anterior <= fin_serializado) {
			return serializado;
		}

		List<String> resultado = new ArrayList<String>(valores_serializados.subList(0, fin_serializado));
		resultado.addAll(valores_anteriores.subList(fin_serializado, fin_anterior));
		return String.join(",", resultado) + ",*";
	}

	private static String purgar_secreto_actualizacion_automatica(String serializado) {
		List<String> valores = Arrays.asList(serializado.split(",", -1));
		int fin = valores.indexOf("*");
		if (fin > 0) {
			valores.set(fin - 1, "");
		}
		return String.join(",", valores);
	}


	public static UserDAO.SaveData preparar_guardado(Usuario usuario) throws IOException {
		String login = usuario.getLogin();
		UserDAO.UserRecord previous = load_user_record(login);
		List<String> accountFields = usuario.serializar_campos();

		Properties extensions = previous == null ? new Properties() : previous.getExtensions();
		extensions.setProperty(FORMER_CLUB_SHARING_PROPERTY,
				Boolean.toString(usuario.isCompartir_entrenamiento_traspasados()));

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

		for (Integer jornada : jornadas) {
			boolean legacyFormat = jornada.intValue() < AsistenteBO.JORNADA_NUEVO_ENTRENO;
			String[] types = new String[4];
			for (int i = 0; i < 4; i++) {
				TIPO_ENTRENAMIENTO type = usuario.getTipo_entrenamiento(i).get(jornada);
				types[i] = legacyFormat && i > 0 ? null : (type == null ? null : type.name());
			}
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
			com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData oldRound =
					previousRounds.get(jornada);
			String coachFallback = oldRound != null && coach != null
					&& oldRound.getCoachPayloadFallback() != null
					&& !hasCoachSkills(coachSkills) ? oldRound.getCoachPayloadFallback() : null;
			String overflow = oldRound == null ? null : oldRound.getTrainingTypeOverflow();
			List<String> unknown = oldRound == null ? Collections.<String>emptyList() : oldRound.getExtensions();
			java.math.BigDecimal assistant = usuario.getNivel_asistentes().get(jornada);
			java.math.BigDecimal junior = usuario.getNivel_juveniles().get(jornada);

			trainingRounds.put(jornada,
					com.formulamanager.sokker.persistence.UserTrainingRoundCodec.create(
							legacyFormat ? 0 : 1, 5, types, overflow, demarcation, coachSkills,
							coachFallback, assistant == null ? null : assistant.toString(),
							junior == null ? null : junior.toString(), unknown));
		}

		String principalLogin = usuario.getUsuario_principal();
		if (principalLogin == null && previous != null) principalLogin = previous.getParentLogin();
		return UserDAO.SaveData.fromRelationalData(login, principalLogin, accountFields,
				Util.nvl(usuario.getNotas()), previous == null ? null : previous.getDeletionRequestedAt(),
				trainingRounds, extensions);
	}

	private static boolean hasCoachSkills(Integer[] skills) {
		for (Integer skill : skills) if (skill != null) return true;
		return false;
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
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

	public static synchronized void solicitar_borrado(String login, long timestamp) throws IOException {
		try {
			if (!user_dao().requestDeletion(login, timestamp))
				throw new IOException("Usuario no encontrado: " + login);
		} catch (java.sql.SQLException e) {
			throw new IOException("Error registrando la solicitud de borrado para " + login, e);
		}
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
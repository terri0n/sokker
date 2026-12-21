package com.formulamanager.sokker.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;

import org.apache.commons.lang3.StringUtils;

import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO;
import com.formulamanager.sokker.bo.NtdbBO;
import com.formulamanager.sokker.bo.UsuarioBO;

public class Jugador implements Comparable<Jugador> {
	// Bloque de entrenamiento
	public class Entrenamiento {
		public int valor_habilidad;
		public boolean abierto_izq;
		public boolean abierto_der;
		public List<Float> puntos_entrenamiento;
		public List<Jugador> jornadas;
		public boolean editable;
		
		public Entrenamiento(int valor_habilidad) {
			this.valor_habilidad = valor_habilidad;
			abierto_izq = true;
			abierto_der = true;
			puntos_entrenamiento = new ArrayList<Float>();
			jornadas = new ArrayList<Jugador>();
			editable = true;
		}
		
		// Suma los puntos obtenidos hasta la edad indicada (relativos a ella)
		public float getPuntos(int edad, TIPO_ENTRENAMIENTO habilidad) {
			float suma = 0F;
			for (int i = 0; i < jornadas.size(); i++) {
				Jugador snapshot = jornadas.get(i);
				if (snapshot.getEdad() <= edad) {
					Usuario usuarioEntrenamiento = snapshot.getUsuario_jornada();
					suma += puntos_entrenamiento.get(i) * (habilidad == TIPO_ENTRENAMIENTO.Condicion ? 1
							: Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), edad - snapshot.getEdad()));
				}
			}
			return suma;
		}

		// Devuelve la suma de pe absoluta
		public float getPuntos(TIPO_ENTRENAMIENTO habilidad, boolean incluir_ultimo) {
			float suma = 0F;
			for (int i = incluir_ultimo ? 0 : 1; i < jornadas.size(); i++) {
				Jugador snapshot = jornadas.get(i);
				Usuario usuarioEntrenamiento = snapshot.getUsuario_jornada();
				float exponente_edad = snapshot.edad - 16;
				float exponente_habilidad = valor_habilidad - habilidad.getFactor(usuarioEntrenamiento);
				suma += (float) (puntos_entrenamiento.get(i)
						* Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), -exponente_edad)
						* Math.pow(usuarioEntrenamiento.getFactor_habilidad(), -exponente_habilidad)
						/ (FACTOR_TALENTO * usuarioEntrenamiento.getFactor_talento()));
			}
			return suma;
		}
	}
	
	protected abstract class Dataset {
		public List<String> data = new ArrayList<String>();
		public List<String> labels = new ArrayList<String>();	// Etiquetas del eje X
		public List<String> borderColor = new ArrayList<String>();
		public String backgroundColor;
		public Float max_valor = 0F;
		public String label;									// T�tulo del dataSet
		
		public Dataset(String borderColor, String backgroundColor, String label) {
			if (borderColor != null) {
				this.borderColor.add("\"" + borderColor + "\"");
			}
			this.backgroundColor = backgroundColor == null ? null : "\"" + backgroundColor + "\"";
			this.label = label == null ? null : "\"" + label + "\"";
		}
		
		public Dataset(String borderColor, String backgroundColor, String label, Jugador jugador, TIPO_ENTRENAMIENTO entrenamiento) {
			this(borderColor, backgroundColor, label);
			
			HashMap<Integer, String> hm_labels = new HashMap<>();
			int min_jornada = 0;

			Jugador it = jugador;
//			Jugador posterior = null;
			while (it != null) {
				// La edad a veces falla en la jornada 12. ¿Será porque no se actualiza el jugador después de cumplir años? En esos casos cojo la de la jornada anterior o la de la siguiente menos 1
				// Tb tengo que restar 1 igualmente. Mirar la gráfica de Euzebiusz Szostek
				// 13/03/2023: lo comento porque falla con los juveniles. De todas formas al añadir el nº de jornada a la etiqueta esto ya no es tan importante
				int edad_label = it.edad;
/*				if (AsistenteBO.getJornadaMod(it.jornada) == 12) {
					if (original != null) {
						edad_label = original.edad - 1;
					} else if (posterior != null) {
						edad_label = posterior.edad - 1;
					}
				}
*/
				// Si no pongo la jornada como prefijo hay veces que se lían los datos
				String prefijo = "[" + it.jornada + "] ";
				String label_x = "\"" + prefijo + edad_label + " " + AsistenteBO.getJornadaMod(it.jornada) + "/13\"";

				Float valor = Util.fnvl(getValor(it, it.getJornada() - it.getPrimera_jornada()));

				if (valor > max_valor) {
					max_valor = valor;
				}
				data.add("{\"x\":" + label_x + ",\"y\":" + valor + "}");
				
				hm_labels.put(it.jornada, label_x);
				if (borderColor == null) {
					this.borderColor.add("\"" + it.getColor_entrenamiento(entrenamiento) + "\"");
				}

				if (it.original == null) {
					min_jornada = it.jornada;
				}
//				posterior = it;
				it = it.original;
			}
			
			// Duplico el primer color para que se pinte tb el punto del principio (estar� al final porque recorremos las jornadas en sentido inverso)
			// y elimino el de la jornada actual (el 1�) porque todav�a no se ha entrenado
			if (borderColor == null && this.borderColor.size() > 0) {
				this.borderColor.add(this.borderColor.get(this.borderColor.size() - 1));
				this.borderColor.remove(0);
			}

			// Añado una etiqueta en blanco en aquellas jornadas en las que no haya habido actualizaci�n 
			for (int i = min_jornada; i <= jornada; i++) {
				labels.add(hm_labels.get(i));
			}
		}
		
		public Float getValor(Jugador j, int x) {
			return getValor(j);
		}

		protected abstract Float getValor(Jugador j);
	}

	public Dataset crearDataset(String color, String backgroundColor, String titulo) {
		return new Dataset(color, backgroundColor, titulo) {
			@Override
			protected Float getValor(Jugador j) {
				return null;
			}
		};
	}

	public static String valores[] = {"tragic", "hopeless", "unsatisfactory", "poor", "weak", "average", "adequate", "good", "solid", "very good", "excellent", "formidable", "outstanding", "incredible", "brilliant", "magical", "unearthly", "divine", "superdivine", "" };
	public static String valores_m[] = {"tr�gico", "terrible", "deficiente", "pobre", "d�bil", "regular", "aceptable", "bueno", "s�lido", "muy bueno", "excelente", "formidable", "destacado", "incre�ble", "brillante", "m�gico", "sobrenatural", "divino", "superdivino", "" };
	public static String valores_f[] = {"tr�gica", "terrible", "deficiente", "pobre", "d�bil", "regular", "aceptable", "buena", "s�lida", "muy buena", "excelente", "formidable", "destacada", "incre�ble", "brillante", "m�gica", "sobrenatural", "divina", "superdivina" };

	public static enum DEMARCACION { GK, DEF, MID, ATT };
	public static enum DEMARCACION_ASISTENTE { GK, DEF, MID, ATT, BANQUILLO, OTRA };	// Los �ndices comunes con Sokker deben coincidir para compatibilizarlo con Sokker -> AsistenteBO#obtener_entrenamiento()

	// Los mantengo para las estad�sticas:
	public static float BASE_TALENTO_HABILIDAD = 1.094f;
	public static float BASE_TALENTO_EDAD = 1.094f;
	public static int FACTOR_TALENTO = 47;

	public final static String GRAY = "#CCCCCC";
	public final static String RED = "#FF0000";
	public final static String ORANGE = "#FF8800";
	public final static String GREEN = "#00AA00";
	public final static String BLUE = "#0000FF";
	public final static String PINK = "#FFC0CB";

/*	public static float FACTOR_RAP = 4.5f;	// 121%
	public static float FACTOR_POR = 5.5f;	// 112%
	public static float FACTOR_DEF = 5.5f;	// 112%
	public static float FACTOR_ANO = 5.5f;	// 112%
	public static float FACTOR_TEC = 6f;	// 107%
	public static float FACTOR_PAS = 6.8f;	// 100%
	public static float FACTOR_CRE = 6.8f;	// 100%
*/	
	private Usuario usuario;

	// Si se trata de un jugador traspasado, el usuario tras el traspaso será el actual y antes del traspaso será usuario2
	private Usuario usuario2;
	// Retain the former-owner login even when that account is not available locally.
	private String usuario2_login;

	private String nombre;
	private Integer pid;
	private String equipo;
	private Integer tid;
	private Integer edad;
	// Original value loaded from persistence; effective historical ages may differ in memory.
	private Integer edadPersistida;
	private Integer valor;
	private Integer jornada;
	
	private Integer jornada_traspaso;	// Primera jornada de entrenamiento en el nuevo club; las anteriores pertenecen al club vendedor

	private String color;
	private DEMARCACION_ASISTENTE demarcacion;				// Legacy FactorX field; Asistente assignments are stored only in grupoId
	private Integer grupoId;						// Identificador persistido del grupo del Asistente
	private transient GrupoJugador grupoJugador;	// Group-specific sumskill configuration loaded from SQLite
	
	private Integer condicion;
	private Integer rapidez;
	private Integer tecnica;
	private Integer pases;
	private Integer porteria;
	private Integer defensa;
	private Integer creacion;
	private Integer anotacion;

	private Integer forma;							// Media para entrenadores
	private Integer pais;
	private Date fecha;
	private Integer tarjetas;
	private Integer nt;
	private Integer lesion;
	private Integer en_venta;						// { 0: no | 1: on sale | 2: transfer ad }
	private Float minutos;							// Realmente es la efectividad del enternamiento
	private DEMARCACION demarcacion_entrenamiento;	// La del partido jugado -> la reemplazo por la que selecciona el usuario en el nuevo sistema de entreno
	private boolean entrenamiento_avanzado;
	private String notas;
	
	private BigDecimal puntos = BigDecimal.ZERO;
	private String icono;
	private Integer edicion;

	private Jugador original;
	private transient boolean originalCompartido;
	private List<String> campos_extra_serializacion = new ArrayList<String>();

	private boolean actualizado;					// "Fiable" para el asistente
	private double talento_min;
	private double talento_max;
	private Double talento;
	private boolean destacar;
	private boolean bot;
	
	private Juvenil juvenil;
	
	// NTDB
	private Integer disciplina_tactica;

	private Integer salario;
	private Integer experiencia;
	private Integer trabajo_en_equipo;
	private Integer altura;
	private Integer peso;	// 3 dígitos sin coma (Dividir entre 10)
	private Integer IMC;	// 4 dígitos sin coma (Dividir entre 100)
	
	private transient String login_duenyo;	// Para enviar sk-mails, no se guarda
	
//	private HashMap<String, List<Entrenamiento>> total_entrenamientos = new HashMap<String, List<Entrenamiento>>();
	public HashMap<TIPO_ENTRENAMIENTO, List<Entrenamiento>> total_entrenamientos2 = new HashMap<TIPO_ENTRENAMIENTO, List<Entrenamiento>>();
	private transient HashMap<TIPO_ENTRENAMIENTO, List<Entrenamiento>> total_entrenamientos_cerca2;

	
	//-----------
	// Funciones
	//-----------

	public Jugador () {
		condicion = 0;
		rapidez = 0;
		tecnica = 0;
		pases = 0;
		porteria = 0;
		defensa = 0;
		creacion = 0;
		anotacion = 0;
		
		edad = 100;
	}
	
	// Entrenador
	public Jugador(Integer[] tr_entrenador) {
		this.setCondicion(tr_entrenador[0]);
		this.setRapidez(tr_entrenador[1]);
		this.setTecnica(tr_entrenador[2]);
		this.setPases(tr_entrenador[3]);
		this.setPorteria(tr_entrenador[4]);
		this.setDefensa(tr_entrenador[5]);
		this.setCreacion(tr_entrenador[6]);
		this.setAnotacion(tr_entrenador[7]);
		if (tr_entrenador.length > 8) {
			// Media
			// Solo se pasa al leer el entrenador de los XML, pero no se guarda
			this.setForma(tr_entrenador[8]);
		}
	}

	public Jugador (Jugador j) {
		condicion = j.condicion;
		rapidez = j.rapidez;
		tecnica = j.tecnica;
		pases = j.pases;
		porteria = j.porteria;
		defensa = j.defensa;
		creacion = j.creacion;
		anotacion = j.anotacion;
		valor = j.valor;
		jornada = j.jornada;
		jornada_traspaso = j.jornada_traspaso;

		// Asistente
		usuario = j.usuario;
		usuario2 = j.usuario2;
		usuario2_login = j.usuario2_login;
		nombre = j.nombre;
		pid = j.pid;
		tid = j.tid;
		fecha = j.fecha;
		edad = j.edad;
		edadPersistida = j.edadPersistida;
		grupoId = j.grupoId;
		grupoJugador = j.grupoJugador;
		pais = j.pais;
		actualizado = j.actualizado;	// Si las habilidades originales eran fiables, las de la copia tb
		
		salario = j.salario;
		experiencia = j.experiencia;
		disciplina_tactica = j.disciplina_tactica;
		trabajo_en_equipo = j.trabajo_en_equipo;
		altura = j.altura;
		peso = j.peso;
		IMC = j.IMC;
		
		talento = j.talento;
		destacar = j.destacar;
		color = j.color;
	}

	public Jugador(Integer pid, String nombre, Integer edad, Integer valor, Integer tid, Usuario usuario) {
		this.pid = pid;
		this.nombre = nombre;
		this.edad = edad;
		this.valor = valor;
		this.tid = tid;
		this.usuario = usuario;
	}

	/**
	 * @param pid
	 * @param valores
	 * @param primero Indica si es el primer jugador del listado. Los originales no tendrán la cabecera
	 * @param nombre Nombre del 1er jugador, para que se vaya propagando
	 * @param edad_anterior Edad de la jornada anterior, para corregir los casos en los que se actualizó el equipo el jueves antes de cumplir años
	 */
	public Jugador(Integer pid, List<String> valores, boolean primero, String nombre, DEMARCACION_ASISTENTE demarcacion, Usuario usuario, Usuario usuario2, Integer edad_anterior) {
        this(pid, valores, primero, nombre, demarcacion, usuario, usuario2, edad_anterior, Integer.MAX_VALUE, false, true);
    }

    /**
     * Legacy import constructor. Former-owner identity is retained without
     * resolving the account while the importer holds its SQLite write transaction.
     */
    public Jugador(Integer pid, List<String> valores, boolean primero, String nombre,
            DEMARCACION_ASISTENTE demarcacion, Usuario usuario, Usuario usuario2,
            Integer edad_anterior, boolean resolveFormerOwner) {
        this(pid, valores, primero, nombre, demarcacion, usuario, usuario2, edad_anterior,
                Integer.MAX_VALUE, false, resolveFormerOwner);
    }

    /**
     * Read-only summary constructor. It parses at most one previous snapshot
     * and skips its training minutes/formation fields.
     */
    public Jugador(Integer pid, List<String> valores, boolean primero, String nombre,
            DEMARCACION_ASISTENTE demarcacion, Usuario usuario, Usuario usuario2,
            Integer edad_anterior, int maxOriginales) {
        this(pid, valores, primero, nombre, demarcacion, usuario, usuario2, edad_anterior, maxOriginales, true, true);
    }

    private Jugador(Integer pid, List<String> valores, boolean primero, String nombre,
            DEMARCACION_ASISTENTE demarcacion, Usuario usuario, Usuario usuario2,
            Integer edad_anterior, int maxOriginales, boolean resumen, boolean resolveFormerOwner) {
        try {
			this.pid = pid;
			this.usuario = usuario;
			this.usuario2 = usuario2;
			this.usuario2_login = usuario2 == null ? null : usuario2.getLogin();
			int i = 0;
	
			if (primero) {
				this.nombre = valores.get(i++);
				tid = Integer.valueOf(valores.get(i++));
				this.demarcacion = valores.get(i++).equals("") ? null : DEMARCACION_ASISTENTE.valueOf(valores.get(i-1));
				pais = Integer.valueOf(valores.get(i++));
                String fechaLegacy = valores.get(i++);
                if (fechaLegacy == null || fechaLegacy.trim().length() == 0) {
                    fecha = null;
                } else {
                    try {
                        fecha = Util.stringToDateTime(fechaLegacy);
                    } catch (ParseException e) {
                        e.printStackTrace();
                    }
                }
    
				actualizado = Boolean.valueOf(valores.get(i++));
	
				tarjetas = valores.get(i++).equals("") ? 0 : Integer.valueOf(valores.get(i-1));
				nt = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
				lesion = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
				en_venta = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
				notas = Util.nnvl(valores.get(i++));
				
				String aux = Util.nvl(valores.get(i));
				if (aux.length() > 0 && aux.charAt(0) == '-') {
					salario = Math.abs(Integer.valueOf(valores.get(i++)));
					altura = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
					peso = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
					IMC = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
	
					aux = Util.nvl(valores.get(i));
					if (aux.length() > 0 && aux.charAt(0) == '-') {
						talento = valores.get(i++).equals("-") ? null : Math.abs(Double.valueOf(valores.get(i-1)));
						destacar = Boolean.valueOf(valores.get(i++));
					}
					
					if (valores.get(i).startsWith("#")) {
						color = valores.get(i++);
						
						if (valores.get(i).startsWith("-")) {
							String login2 = Util.nnvl(valores.get(i++).substring(1));
							this.usuario2_login = login2;
							if (login2 != null && resolveFormerOwner) {
								this.usuario2 = UsuarioBO.leer_usuario(login2, false);
							}
						}

						if (valores.get(i).startsWith("-")) {
							bot = Boolean.valueOf(valores.get(i++).substring(1));
						}
					}
				}
			} else {
				this.nombre = nombre;
				this.demarcacion = demarcacion;
			}
	
			jornada = Integer.valueOf(valores.get(i++));
			edad = Integer.valueOf(valores.get(i++));
			// Corrección de la edad
			if (AsistenteBO.getJornadaMod(jornada + 1) == 0 && edad_anterior != null) {
				edad = edad_anterior;
			}
			
			valor = Util.stringToInteger(valores.get(i++));
	
			condicion = Util.stringToInteger(valores.get(i++));
			rapidez = Util.stringToInteger(valores.get(i++));
			tecnica = Util.stringToInteger(valores.get(i++));
			pases = Util.stringToInteger(valores.get(i++));
			porteria = Util.stringToInteger(valores.get(i++));
			defensa = Util.stringToInteger(valores.get(i++));
			creacion = Util.stringToInteger(valores.get(i++));
			anotacion = Util.stringToInteger(valores.get(i++));
	
			// Para que funcione en jugadores con el formato sin lesión y con lesión
			String aux = Util.nvl(valores.get(i));
			if (aux.length() > 0 && aux.charAt(0) == '-') {
				lesion = Math.abs(Integer.valueOf(valores.get(i++)));
			}
			forma = Util.stringToInteger(valores.get(i++));
	//System.out.println(this.nombre + " " + jornada);
            if (resumen) {
                // Not displayed in the main table; do not materialize training state.
                i += 2;
                demarcacion_entrenamiento = null;
                minutos = 0F;
            } else {
                demarcacion_entrenamiento = valores.get(i++).equals("") ? null : DEMARCACION.valueOf(valores.get(i-1));
                minutos = Float.valueOf(valores.get(i++));
            }
	
			aux = i >= valores.size() ? "" : Util.nvl(valores.get(i));
			if (aux.length() > 0 && aux.charAt(0) == '-') {
				experiencia = Math.abs(Integer.valueOf(valores.get(i++)));
				disciplina_tactica = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
				trabajo_en_equipo = valores.get(i++).equals("") ? null : Integer.valueOf(valores.get(i-1));
			}
			
			if (jornada >= AsistenteBO.JORNADA_NUEVO_ENTRENO) {
				entrenamiento_avanzado = Boolean.valueOf(valores.get(i++));
			}
			
			if (valores.size() > i && !valores.get(i).equals("*")) {
                List<String> sublista = new ArrayList<String>(valores.subList(i, valores.size()));
                if (!sublista.isEmpty() && "*".equals(sublista.get(sublista.size() - 1))) {
                    sublista.remove(sublista.size() - 1);
                }
                if (maxOriginales <= 0) {
                    // Summary instances are read-only; keep the older history opaque.
                    campos_extra_serializacion = sublista;
                } else {
                    try {
                        Jugador anterior = new Jugador(pid, valores.subList(i, valores.size()), false,
                                this.nombre, this.demarcacion, usuario, this.usuario2, edad,
                                maxOriginales - 1, resumen, resolveFormerOwner);
                        if (Objects.equals(anterior.getJornada(), jornada)) campos_extra_serializacion = sublista;
                        else original = anterior;
                    } catch (RuntimeException formato_desconocido) {
                        campos_extra_serializacion = sublista;
                    }
                }
            }
		} catch (Exception e) {
			throw new RuntimeException("Error reading player " + Util.nvl(nombre) + " [" + pid + "] from " + usuario.getDef_equipo(), e);
		}
	}

	/**
	 * Inicializar entrenador
	 * @param valores
	 */
	public Jugador(String valores) {
		String[] split = valores.split(";");
		int i = 0;
		condicion = Util.stringToInteger(split[i++]);
		rapidez = Util.stringToInteger(split[i++]);
		tecnica = Util.stringToInteger(split[i++]);
		pases = Util.stringToInteger(split[i++]);
		porteria = Util.stringToInteger(split[i++]);
		defensa = Util.stringToInteger(split[i++]);
		creacion = Util.stringToInteger(split[i++]);
		anotacion = Util.stringToInteger(split[i++]);
	}

	
	@Override
	public boolean equals(Object j) {
		return j instanceof Jugador && ((Jugador)j).getPid().equals(pid);
	}
	
	public Integer max_habilidad() {
		int max = condicion;
		max = Math.max(max, rapidez);
		max = Math.max(max, tecnica);
		max = Math.max(max, pases);
		max = Math.max(max, porteria);
		max = Math.max(max, defensa);
		max = Math.max(max, creacion);
		max = Math.max(max, anotacion);
		return max;
	}
	
	@Override
	public int compareTo(Jugador j) {
		if (puntos.compareTo(j.getPuntos()) != 0) {
			return -puntos.compareTo(j.getPuntos());
		} else if (original.jornada.compareTo(j.original.getJornada()) != 0) {
			return -original.jornada.compareTo(j.original.getJornada());
		} else if (edad.compareTo(j.getEdad()) != 0) {
			return edad.compareTo(j.getEdad());
		} else if (max_habilidad().compareTo(j.max_habilidad()) != 0) {
			return -max_habilidad().compareTo(j.max_habilidad());
		} else {
			return -valor.compareTo(j.getValor());
		}
	}

	public Integer getJornadaProyeccion() {
		// Sumo uno porque "jornada" es la de la �ltima actualizaci�n, q es la jornada anterior
		return AsistenteBO.getJornadaMod(jornada + 1);
	}

	public Integer getJornadaMod() {
		return AsistenteBO.getJornadaMod(jornada);
	}

	public static String desp(String lang, String name, Integer indice, boolean numeros) {
		return desp(lang, name, indice, numeros, 18);
	}
	
	public static String desp(String lang, String name, Integer indice, boolean numeros, Integer max) {
		String gender;
		try {
			gender = Util.getTexto(lang, "skills.gender_" + name);
		} catch (Exception e) {
			gender = "m";
		}
		
		String[] valores = new String[19];
		for (int i = 0 ; i <= 18; i++) {
			valores[i] = (numeros ? i + " - " : "") + Util.getTexto(lang, "skills.skill" + i + gender);
		}
		
		String cad = "<select name='" + name + "'>";
		Integer i = 0;
		for (String s : valores) {
			if (i <= max) {
				cad += "<option value='" + i + "' " + (i.equals(indice) ? "selected" : "") + ">" + s + "</option>";
				i++;
			}
		}
		cad += "</select>";
		
		return cad;
	}

//	public static String despDemarcacion(DEMARCACION demarcacion) {
//		return despDemarcacion(demarcacion.name(), DEMARCACION.values(), null);
//	}

	public static String despDemarcacion(DEMARCACION_ASISTENTE demarcacion) {
		return despDemarcacion(demarcacion.name(), DEMARCACION.values(), null);
	}

	public static String despDemarcacion_asistente(DEMARCACION_ASISTENTE demarcacion, Usuario usuario) {
		return despDemarcacion(demarcacion == null ? null : demarcacion.name(), DEMARCACION_ASISTENTE.values(), usuario);
	}

	public static String despDemarcacion(String demarcacion, Enum<?>[] values, Usuario usuario) {
		try {
			String cad = "<select name='demarcacion'>";
			for (Enum<?> d : values) {
				if (d != DEMARCACION_ASISTENTE.BANQUILLO || usuario.isMostrar_banquillo()) {
					cad += "<option value='" + d.name() + "' " + (d.name().equals(demarcacion) ? "selected" : "") + ">";
					if (d == DEMARCACION_ASISTENTE.BANQUILLO) {
						cad += Util.getTexto(usuario.getLocale(), "common.bench");
					} else if (d == DEMARCACION_ASISTENTE.OTRA) {
						cad += Util.getTexto(usuario.getLocale(), "common.other_position");
					} else {
						cad += d.name();
					}
					cad +=  "</option>";
				}
			}
			cad += "</select>";
			
			return cad;
		} catch (Exception e) {
			e.printStackTrace();
			return "";
		}
	}
	
	public static Comparator<? super Jugador> getComparator() {
		return new Comparator<Jugador>() {
			@Override
			public int compare(Jugador o1, Jugador o2) {
				if (o1.demarcacion == o2.demarcacion) {
					return -o1.valor.compareTo(o2.valor);
				} else if (o1.demarcacion == null) {
					return 1;
				} else if (o2.demarcacion == null) {
					return -1;
				} else {
					return o1.demarcacion.compareTo(o2.demarcacion);
				}
			}
		};
	}

	public String serializar(boolean primero) {
		List<String> valores = new ArrayList<String>();
		if (primero) {
			valores.add(nombre);
			valores.add(tid+"");
			valores.add(demarcacion == null ? "" : demarcacion.name());
			valores.add(pais+"");
			valores.add(Util.dateTimeToString(fecha));
			valores.add(Util.nvl(actualizado));
			valores.add(Util.nvl(tarjetas));
			valores.add(Util.nvl(nt));
			valores.add(Util.nvl(lesion));
			valores.add(Util.nvl(en_venta));
			valores.add(Util.nvl(notas).replace(",", "."));
			
			valores.add("-" + Util.invl(salario));
			valores.add(Util.nvl(altura));
			valores.add(Util.nvl(peso));
			valores.add(Util.nvl(IMC));

			valores.add("-" + Util.nvl(talento));
			valores.add(Util.nvl(destacar));

			valores.add(color == null ? "#" : color);
			valores.add("-" + Util.nvl(getUsuario2Login()));
			valores.add("-" + bot);
		}
		
		valores.add(jornada+"");
		valores.add(edad+"");
		valores.add(Util.nvl(Util.integerToString(valor)));
		
		valores.add(Util.nvl(Util.integerToString(condicion)));
		valores.add(Util.nvl(Util.integerToString(rapidez)));
		valores.add(Util.nvl(Util.integerToString(tecnica)));
		valores.add(Util.nvl(Util.integerToString(pases)));
		valores.add(Util.nvl(Util.integerToString(porteria)));
		valores.add(Util.nvl(Util.integerToString(defensa)));
		valores.add(Util.nvl(Util.integerToString(creacion)));
		valores.add(Util.nvl(Util.integerToString(anotacion)));
		
		valores.add("-" + Util.invl(lesion));
		valores.add(Util.nvl(Util.integerToString(forma)));
		valores.add(demarcacion_entrenamiento == null ? "" : demarcacion_entrenamiento.name());
		valores.add(Util.fnvl(minutos)+"");
		
		valores.add("-" + Util.invl(experiencia));
		valores.add(Util.nvl(disciplina_tactica));
		valores.add(Util.nvl(trabajo_en_equipo));

		if (jornada >= AsistenteBO.JORNADA_NUEVO_ENTRENO) {
			valores.add(entrenamiento_avanzado + "");
		}

		String serializacion_original = "";
		// Evito bucles infinitos
		if (original != null && !originalCompartido && (!Objects.equals(jornada, original.getJornada()) || original.tiene_campos_extra_serializacion())) {
            serializacion_original = "," + original.serializar(false);
        }
        if (!campos_extra_serializacion.isEmpty()) {
            serializacion_original += "," + String.join(",", campos_extra_serializacion);
        }

		// Concateno los datos y un asterisco al final para asegurarme de que no disminuye el nº de campos al leer el archivo
		return String.join(",", valores) + serializacion_original + (primero ? ",*" : "");
	}
	
	public String serializar_entrenador() {
		List<String> valores = new ArrayList<String>();
		
		valores.add(Util.nvl(Util.integerToString(condicion)));
		valores.add(Util.nvl(Util.integerToString(rapidez)));
		valores.add(Util.nvl(Util.integerToString(tecnica)));
		valores.add(Util.nvl(Util.integerToString(pases)));
		valores.add(Util.nvl(Util.integerToString(porteria)));
		valores.add(Util.nvl(Util.integerToString(defensa)));
		valores.add(Util.nvl(Util.integerToString(creacion)));
		valores.add(Util.nvl(Util.integerToString(anotacion)));
		
		return String.join(";", valores);
	}
	
	public String getValor_bbcode() {
		if (valor == null) {
			return "";
		} else {
//			if (original == null || original.valor == null || valor.compareTo(original.valor) == 0) {
				return "[money=" + usuario.getCountryID() + "]" + getValor_pais() + "[/money]";
/*			} else if (valor.compareTo(original.valor) < 0) {
				return "[color=salmon][money=" + usuario.getCountryID() + "]" + getValor_pais() + "[/money][/color]";
			} else {
				return "[color=lightgreen][money=" + usuario.getCountryID() + "]" + getValor_pais() + "[/money][/color]";
			}
*/		}
	}

	public String getHabilidad_bbcode(Integer valor, Integer original, String habilidad, boolean juveniles) {
		if (valor == null) {
			return "";
		} else {
			String gender;
			try {
				gender = Util.getTexto(usuario.getLocale(), "skills.gender_" + habilidad);
			} catch (Exception e) {
				gender = "m";
			}

			String texto = Util.getTexto(usuario.getLocale(), "skills.skill" + valor + gender);
			if (juveniles) {
				texto = StringUtils.rightPad(texto, 12 + (usuario.isNumeros() ? 5 : 0), '.');
			}
			
			if (juveniles && original == null) {
				return "[b][color=silver]" + texto + "[/color]" + (usuario.isNumeros() ? " [" + valor + "]" : "") + "[/b]";
			} else if (original == null || valor.compareTo(original) == 0) {
				return "[b]" + texto + (usuario.isNumeros() ? " [" + valor + "]" : "") + "[/b]";
			} else if (valor.compareTo(original) < 0) {
				return "[b][color=salmon]" + texto + "[/color]" + (usuario.isNumeros() ? " [" + valor + "]" : "") + "[/b]";
			} else {
				return "[b][color=lightgreen]" + texto + "[/color]" + (usuario.isNumeros() ? " [" + valor + "]" : "") + "[/b]";
			}
		}
	}

	public String getClase_cambio(Integer valor, Integer original, String skill) {
		String resp = "";
		if (demarcacion != null && skill != null) {
			resp += " " + demarcacion.name() + "_" + skill;
		}
		
		if (this instanceof Juvenil || getFecha() != null) {
			// Solo compara valores si el �ltimo valor fue actualizado en la �ltima semana
			Calendar c = Calendar.getInstance();
			if (getFecha() != null) {
				c.setTime(getFecha());
				c.add(Calendar.DAY_OF_MONTH, 7);
			}
			if (this instanceof Juvenil || !c.getTime().before(new Date())) {
				resp += (valor == null || original == null || valor.equals(original) ? "" : valor.compareTo(original) < 0 ? " cambio_bajada" : " cambio_subida");
			}
		}
		
		return resp;
	}

	public String getClase_minimo(Integer valor, Integer original, String skill) {
		return (valor == null || valor <= 5 ? " " : valor >= 8 ? " negrita" : "")
				+ getClase_cambio(valor, original, skill);
	}

	public String getClase(Integer valor, Integer original, String skill) {
		return (demarcacion == null || skill == null ? "" : " " + demarcacion.name() + "_" + skill)
				+ (valor == null || original == null || valor.equals(original) ? "" : valor.compareTo(original) < 0 ? " bajada" : " subida");
	}

	public String getClase_valor() {
		return getClase(valor, original == null ? null : original.valor, null);
	}

	public String getClase_forma() {
		return getClase(forma, original == null ? null : original.forma, null);
	}

	/**
	 * Copiada de @link #getEntrenamientosTemporada2(TIPO_ENTRENAMIENTO habilidad, Entrenamiento entrenamiento_act)
	 * @param habilidad
	 * @return
	 */
	private String getClase_cerca_de_subir(TIPO_ENTRENAMIENTO habilidad) {
		try {
			Integer valor = getValor_habilidad(habilidad);
			
			// Si el valor de la habilidad está al máximo, no puede subir más
			if (valor != null && (habilidad == TIPO_ENTRENAMIENTO.Condicion && valor < 11 || habilidad != TIPO_ENTRENAMIENTO.Condicion && valor < 18)) {
				List<Entrenamiento> entrenamientos = total_entrenamientos_cerca2 == null ? null : total_entrenamientos_cerca2.get(habilidad);
		
				if (entrenamientos != null) {
					// Puntos de entrenamientos efectivos - puntos de entrenamiento necesitados -> lo acumulamos en el siguiente entrenamiento
					float resto = 0F;
					int edad_resto = 0;
					int prediccion = Integer.MAX_VALUE;
					float suma = 0f;
					for (Entrenamiento entrenamiento : entrenamientos) {
						suma = entrenamiento.getPuntos(edad, habilidad);
						float exponente_edad = edad - 16;
						Usuario usuarioEntrenamiento = entrenamiento.jornadas.get(0).getUsuario_jornada();
						float exponente_habilidad = entrenamiento.valor_habilidad - habilidad.getFactor(usuarioEntrenamiento);
						prediccion = habilidad == TIPO_ENTRENAMIENTO.Condicion ? 80 : (int)Math.round(getTalento_medio()
								* Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), exponente_edad)
								* Math.pow(usuarioEntrenamiento.getFactor_habilidad(), exponente_habilidad)
								* FACTOR_TALENTO * usuarioEntrenamiento.getFactor_talento());
						
						if (habilidad != TIPO_ENTRENAMIENTO.Condicion) {
							float resto_actual = resto * (float)Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), entrenamiento.jornadas.get(0).getEdad() - edad_resto);
							resto = suma + resto_actual > prediccion ? suma + resto_actual - prediccion : 0F;
							// Limito el resto a los puntos de entrenamiento del �ltimo entrenamiento
							// NOTA: como el resto va aumentando en funci�n de los a�os cumplidos, tengo que hacer lo mismo con los puntos del último entrenamiento
							float equivalente_ultimo_entrenamiento = entrenamiento.puntos_entrenamiento.get(0)
								* (float)Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), entrenamiento.jornadas.get(0).getEdad() - edad_resto);
							resto = Math.min(resto, equivalente_ultimo_entrenamiento);
							edad_resto = entrenamiento.jornadas.get(0).getEdad();
						}
					}
					int extra = (int)(suma + resto * Math.pow(getUsuario_jornada().getFactor_edad(habilidad), edad - edad_resto));
					
					if (prediccion - extra < 100) {
						return " cerca";
					}
				}
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		
		return "";
	}

	public String getClase_condicion() {
		return getClase_minimo(condicion, original == null ? null : original.condicion, "CON") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Condicion);
	}

	public String getClase_rapidez() {
		return getClase_minimo(rapidez, original == null ? null : original.rapidez, "RAP") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Rapidez);
	}

	public String getClase_tecnica() {
		return getClase_minimo(tecnica, original == null ? null : original.tecnica, "TEC") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Tecnica);
	}

	public String getClase_pases() {
		return getClase_minimo(pases, original == null ? null : original.pases, "PAS") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Pases);
	}

	public String getClase_porteria() {
		return getClase_minimo(porteria, original == null ? null : original.porteria, "POR") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Porteria);
	}

	public String getClase_defensa() {
		return getClase_minimo(defensa, original == null ? null : original.defensa, "DEF") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Defensa);
	}

	public String getClase_creacion() {
		return getClase_minimo(creacion, original == null ? null : original.creacion, "CRE") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Creacion);
	}

	public String getClase_anotacion() {
		return getClase_minimo(anotacion, original == null ? null : original.anotacion, "ANO") + getClase_cerca_de_subir(TIPO_ENTRENAMIENTO.Anotacion);
	}
	
	public String getClase_fecha() {
		Calendar rojo = Calendar.getInstance();
		rojo.add(Calendar.MONTH, -3);
		Calendar verde = Calendar.getInstance();
		verde.add(Calendar.DAY_OF_MONTH, -7);
		return fecha == null ? "" : fecha.compareTo(rojo.getTime()) <= 0 ? "rojo" : fecha.compareTo(verde.getTime()) >= 0 ? "verde" : "";
	}

	public String getClase_experiencia() {
		return getClase(experiencia, original == null ? null : original.experiencia, null);
	}

	public String getClase_disciplina_tactica() {
		return getClase(disciplina_tactica, original == null ? null : original.disciplina_tactica, null);
	}

	public String getClase_trabajo_en_equipo() {
		return getClase(trabajo_en_equipo, original == null ? null : original.trabajo_en_equipo, null);
	}

	public String getTitle_forma() {
		return original == null || original.forma == null || original.forma.equals(forma) ? "" : new DecimalFormat("+#;-#").format(forma - original.forma);
	}
	
	public String getTitle_valor() {
		return original == null || original.valor == null || original.valor.equals(valor) ? "" : new DecimalFormat("+#,###;-#,###").format(valor - original.valor);
	}

	public String getTitle_condicion() {
		return condicion == null || original == null || original.condicion == null || original.condicion.equals(condicion) ? "" : new DecimalFormat("+#;-#").format(condicion - original.condicion);
	}
	
	public void copiar_valores_publicos (Jugador j) {
		if (j != null) {
			jornada = j.jornada;
			valor = j.valor;
			forma = j.forma;
			tarjetas = j.tarjetas;
			nt = j.nt;
			lesion = j.lesion;
			en_venta = j.en_venta;
			edad = j.edad;
			tid = j.tid;	// Para que se actualice en jugadores de las selecciones
			experiencia = j.experiencia;
			trabajo_en_equipo = j.trabajo_en_equipo;
			disciplina_tactica = j.disciplina_tactica;
			pais = j.pais;
			bot = j.bot;
		}
	}
	
	public Integer getValor_habilidad(TIPO_ENTRENAMIENTO habilidad) {
		switch(habilidad) {
			case Condicion:	
				return condicion;
			case Rapidez:
				return rapidez;
			case Tecnica:
				return tecnica;
			case Pases:
				return pases;
			case Porteria:
				return porteria;
			case Defensa:
				return defensa;
			case Creacion:
				return creacion;
			case Anotacion:
				return anotacion;
		}
		return null;
	}

	public void setValor_habilidad(int nivel, TIPO_ENTRENAMIENTO habilidad) {
		switch(habilidad) {
			case Condicion:	
				condicion = nivel;
				break;
			case Rapidez:
				rapidez = nivel;
				break;
			case Tecnica:
				tecnica = nivel;
				break;
			case Pases:
				pases = nivel;
				break;
			case Porteria:
				porteria = nivel;
				break;
			case Defensa:
				defensa = nivel;
				break;
			case Creacion:
				creacion = nivel;
				break;
			case Anotacion:
				anotacion = nivel;
				break;
			default:
				throw new RuntimeException("Valor de habilidad incorrecto");
		}
	}

	public static float getFactor_entrenamiento_directo(Usuario usuario, Integer jornada, TIPO_ENTRENAMIENTO habilidad) {
		Jugador entrenador = usuario.getEntrenador_principal().getOrDefault(jornada, usuario.getEntrenador_principal().get(usuario.getDef_jornada()));
		int nivel_entrenador = entrenador == null ? 16 : entrenador.getValor_habilidad(habilidad);
//		return Math.max(nivel_entrenador - 6, 0) / 10f;
		return (nivel_entrenador + 0.5f) / 16.5f;
	}
	
	public BigDecimal getNivel_asistentes(Integer jornada) {
		return getNivel_asistentes(getUsuario_jornada(), jornada);
	}

	private BigDecimal getNivel_asistentes(Usuario usuarioEntrenamiento, Integer jornada) {
		BigDecimal nivel_asistentes = usuarioEntrenamiento == null ? null
				: usuarioEntrenamiento.getNivel_asistentes().get(jornada);
		if (nivel_asistentes == null && usuarioEntrenamiento != null) {
			nivel_asistentes = usuarioEntrenamiento.getNivel_asistentes().get(usuarioEntrenamiento.getDef_jornada());
		}
		return nivel_asistentes == null ? new BigDecimal("16.25") : nivel_asistentes.min(new BigDecimal("16.25"));
	}
	public static Comparator<Jugador> getComparator_nombre() {
		return new Comparator<Jugador>() {
			@Override
			public int compare(Jugador j1, Jugador j2) {
				if (j1 != null && j2 != null) {
					return j1.getNombre().compareTo(j2.getNombre());
				} else if (j1 == null) {
					return 1;
				} else {
					return -1;
				}
			}
		};
	}

	public float getMinutos_entrenamiento_nuevo(TIPO_ENTRENAMIENTO habilidad) {
		Usuario usuarioEntrenamiento = getUsuario_jornada();
		BigDecimal nivel_asistentes = getNivel_asistentes(usuarioEntrenamiento, jornada);
		float factor_entrenamiento_directo = getFactor_entrenamiento_directo(usuarioEntrenamiento, jornada, habilidad);
		float factor_entrenamiento_residual = usuarioEntrenamiento.getFactor_residual()
				* (factor_entrenamiento_directo + nivel_asistentes.divide(new BigDecimal("16.25"), RoundingMode.HALF_UP).floatValue()) / 2f;
		float factor_entrenamiento_directo_sin_residual = (1f - usuarioEntrenamiento.getFactor_residual());

		float residual = Math.min(100f, this.minutos) * factor_entrenamiento_residual;

		if (!entrenamiento_avanzado) {
			factor_entrenamiento_directo *= usuarioEntrenamiento.getFactor_formacion();
		}

		float directo = Math.min(100f, this.minutos) * factor_entrenamiento_directo * factor_entrenamiento_directo_sin_residual;

		if (demarcacion_entrenamiento == null
				|| usuarioEntrenamiento.getTipo_entrenamiento(demarcacion_entrenamiento.ordinal()).get(jornada) == habilidad) {
			switch (habilidad) {
				case Condicion:
					return 100f * factor_entrenamiento_directo * factor_entrenamiento_directo_sin_residual + residual;
				case Rapidez:
				case Tecnica:
				case Pases:
					return directo + residual;
				case Porteria:
					return demarcacion_entrenamiento == DEMARCACION.GK ? directo + residual : 0f;
				case Defensa:
					return demarcacion_entrenamiento == DEMARCACION.DEF ? directo + residual : residual;
				case Creacion:
					return demarcacion_entrenamiento == DEMARCACION.MID ? directo + residual : residual;
				case Anotacion:
					return demarcacion_entrenamiento == DEMARCACION.ATT ? directo + residual : residual;
				default:
					throw new RuntimeException("Entrenamiento incorrecto: " + habilidad);
			}
		} else {
			switch (habilidad) {
				case Condicion:
					return 100f * factor_entrenamiento_residual - 5f;
				case Porteria:
					return demarcacion_entrenamiento == DEMARCACION.GK ? residual : 0f;
				case Anotacion:
					return residual;
				default:
					return residual;
			}
		}
	}
	
	public float getMinutos_entrenamiento(TIPO_ENTRENAMIENTO habilidad) {
		// National-team and incomplete historical snapshots may not contain
		// training minutes. They contribute no calculable training points.
		// Check before entering either calculation path, both of which may
		// unbox this.minutos.
		if (minutos == null) {
			return 0f;
		}
		Usuario usuarioEntrenamiento = getUsuario_jornada();
		if (jornada >= AsistenteBO.JORNADA_NUEVO_ENTRENO) {
			return Math.min(100f, getMinutos_entrenamiento_nuevo(habilidad));
		} else {
			BigDecimal nivel_asistentes = getNivel_asistentes(usuarioEntrenamiento, jornada);
			float factor_entrenamiento_directo = getFactor_entrenamiento_directo(usuarioEntrenamiento, jornada, habilidad);
			float factor_entrenamiento_residual = usuarioEntrenamiento.getFactor_residual() * 10f
					* (factor_entrenamiento_directo + nivel_asistentes.divide(new BigDecimal("16.25"), RoundingMode.HALF_UP).floatValue()) / 2f;

			float minutos = Math.min(this.minutos == null ? 0 : this.minutos, 100);
			float directo = minutos * factor_entrenamiento_directo;
			float residual = minutos * factor_entrenamiento_residual / 9.45f;

			if (demarcacion_entrenamiento == null && habilidad != TIPO_ENTRENAMIENTO.Condicion) {
				return 0f;
			} else if (usuarioEntrenamiento.getTipo_entrenamiento(0).get(jornada) == habilidad) {
				switch (habilidad) {
					case Condicion:
						return 100f * factor_entrenamiento_directo;
					case Rapidez:
						return directo;
					case Anotacion:
						switch (demarcacion_entrenamiento) {
							case ATT: return directo;
							case MID: return directo / 2f;
							default: return directo * 0.2f;
						}
					case Pases:
					case Creacion:
						if (usuarioEntrenamiento.getDemarcacion().get(jornada) == DEMARCACION.MID) {
							return demarcacion_entrenamiento == DEMARCACION.MID ? directo : residual;
						}
						return usuarioEntrenamiento.getDemarcacion().get(jornada) == demarcacion_entrenamiento
								|| demarcacion_entrenamiento == DEMARCACION.MID ? directo / 2f : residual;
					case Defensa:
					case Tecnica:
						return usuarioEntrenamiento.getDemarcacion().get(jornada) == demarcacion_entrenamiento
								? directo : residual;
					case Porteria:
						return demarcacion_entrenamiento == DEMARCACION.GK ? directo : 0f;
					default:
						throw new RuntimeException("Entrenamiento incorrecto: " + habilidad);
				}
			} else {
				switch (habilidad) {
					case Condicion:
						return 100f * factor_entrenamiento_residual / 9f - 5f;
					case Porteria:
						return demarcacion_entrenamiento == DEMARCACION.GK ? residual : 0f;
					case Anotacion:
						return demarcacion_entrenamiento == DEMARCACION.ATT ? residual : residual / 1.1f;
					default:
						return residual;
				}
			}
		}
	}
	
	public String getEntrenamientoExtra() {
		return getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Condicion, null) / 80f
				+ "," +
				getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Rapidez, null) / 100f
				+ "," +
				getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Tecnica, null) / 100f
				+ "," +
				getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Pases, null) / 100f
				+ "," +
				getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Porteria, null) / 100f
				+ "," +
				getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Defensa, null) / 100f
				+ "," +
				getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Creacion, null) / 100f
				+ "," +
				getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Anotacion, null) / 100f;
	}
	
	public float getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO habilidad, Integer nivel) {
		Integer nivel_actual = getValor_habilidad(habilidad);
		
		if (nivel == null || nivel.equals(nivel_actual)) {
			float puntos_entrenamiento = lesion != null && lesion > 7 ? 0 : getMinutos_entrenamiento(habilidad);
			Usuario usuarioEntrenamiento = getUsuario_jornada();
			puntos_entrenamiento = puntos_entrenamiento / (float)Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), this.edad - 16);

			// NOTA: al acceder a esta función desde jugadores.tag, en los originales se pierde el usuario. No sé por qué
			// Lo apaño de esta forma
			// Legacy snapshots may lack an owner, but a shared former-club
			// snapshot already has its real owner and must not be overwritten.
			if (original != null && original.getUsuario() == null) {
				original.setUsuario(usuario);
			}
			
			return puntos_entrenamiento + (original == null ? 0f : original.getEntrenamientoExtraNivel(habilidad, nivel_actual));
		} else {
			return 0f;
		}
	}
	
	public List<Entrenamiento> getEntrenamientosTemporada2(TIPO_ENTRENAMIENTO habilidad, Entrenamiento entrenamiento_act) {
		List<Entrenamiento> entrenamientos = new ArrayList<Entrenamiento>();

		// Mstyslav Pidchenko tenía las habilidades antiguas a null. Esos snapshots
		// no aportan un nivel, pero tampoco deben cortar el histórico anterior.
		Integer valor = getValor_habilidad(habilidad);
		if (valor != null) {
			float puntos_entrenamiento = lesion != null && lesion > 7 ? 0 : getMinutos_entrenamiento(habilidad);
			if (entrenamiento_act.valor_habilidad == valor) {
				entrenamiento_act.jornadas.add(this);
				entrenamiento_act.puntos_entrenamiento.add(puntos_entrenamiento);
			} else {
				entrenamiento_act.abierto_izq = false;
				if (entrenamiento_act.jornadas.size() > 0) {
					entrenamientos.add(entrenamiento_act);
				}
				
				entrenamiento_act = new Entrenamiento(valor);
				entrenamiento_act.abierto_der = false;
				entrenamiento_act.jornadas.add(this);
				entrenamiento_act.puntos_entrenamiento.add(puntos_entrenamiento);
			}
		}

		if (original != null) {
			entrenamientos.addAll(original.getEntrenamientosTemporada2(habilidad, entrenamiento_act));
		} else if (entrenamiento_act.jornadas.size() > 0) {
			entrenamientos.add(entrenamiento_act);				
		}
		return entrenamientos;
	}
	
	public int getMin_edad() {
		if (original != null) {
			return original.getMin_edad();
		} else {
			return edad;
		}
	}

	public float puntos_pretemporada(HashMap<String, List<Entrenamiento>> total_entrenamientos, TIPO_ENTRENAMIENTO habilidad, int edad) {
		List<Entrenamiento> entrenamientos = total_entrenamientos.get(edad + "_" + habilidad.name());
		List<Entrenamiento> entrenamientos_pretemporada = total_entrenamientos.get((edad - 1) + "_" + habilidad.name());
		
		// Si el 1er entrenamiento est� cerrado por la izquierda o la temporada anterior no ten�a entrenamientos
		if (!entrenamientos.get(0).abierto_izq || entrenamientos_pretemporada == null) {
			return 0f;
		} else {
			float acumulado;
			// Si solo hay un entrenamiento y est� abierto por la izquierda
			if (entrenamientos_pretemporada.size() == 1 && entrenamientos_pretemporada.get(0).abierto_izq) {
				acumulado = puntos_pretemporada(total_entrenamientos, habilidad, edad - 1);
			} else {
				acumulado = 0f;
			}
			
			return acumulado + Util.sumar(entrenamientos_pretemporada.get(entrenamientos_pretemporada.size() - 1).puntos_entrenamiento) * (habilidad == TIPO_ENTRENAMIENTO.Condicion ? 1f : usuario.getFactor_edad(habilidad));
		}
	}
	
	public double getTalento_medio() {
		return talento != null ? talento : Math.max(3d, (Util.dnvl(talento_min) + Util.dnvl(talento_max)) / 2d);
	}
	
	/**
	 * Muestra los entrenamientos calculados en {@link #calcular_entrenamiento()}
	 * NOTA: copiada de #getEntrenamiento(TIPO_ENTRENAMIENTO habilidad, int edad)
	 * 
	 * @param habilidad
	 * @param edad
	 * @return
	 */
	public String getEntrenamiento(TIPO_ENTRENAMIENTO habilidad, int edad) {
		String gender = Util.getTexto(usuario.getLocale(), "skills.gender_" + habilidad.getIngles());
		List<Entrenamiento> entrenamientos = total_entrenamientos2.get(habilidad);
		String salida = "";

		if (entrenamientos != null) {
			if (edad == getMin_edad()) {
				Jugador j = entrenamientos.get(0).jornadas.get(entrenamientos.get(0).jornadas.size() - 1);
				if (j.getJornada() - 1 < AsistenteBO.JORNADA_NUEVO_ENTRENO) {
					salida += "<div title='" + Util.getTexto(usuario.getLocale(), "common.append") + "' class='nuevo' onclick='entrenamiento_click($(this), \"" + Util.escapeJS(nombre) + "\", " + 0 + ", " + 0 + ", " + (j.getJornada() - 1) + ", \"" + (j.demarcacion_entrenamiento == null ? "" : j.demarcacion_entrenamiento.name()) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(0).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getDemarcacion().get(j.jornada) + "\", " + pid + ", " + entrenamientos.get(0).valor_habilidad + ", " + habilidad.ordinal() + ", true)'>+</div>";
				} else {
					Jugador entrenador = j.getUsuario_jornada().getEntrenador_principal().get(j.jornada);
					salida += "<div title='" + Util.getTexto(usuario.getLocale(), "common.append") + "' class='nuevo' onclick='entrenamiento_click($(this), \"" + Util.escapeJS(nombre) + "\", " + 0 + ", " + 0 + ", " + (j.getJornada() - 1) + ", \"" + (j.demarcacion_entrenamiento == null ? "" : j.demarcacion_entrenamiento.name()) + "\", null, null, " + pid + ", " + entrenamientos.get(0).valor_habilidad + ", " + habilidad.ordinal() + ", true, \"" + (entrenador == null ? "" : entrenador.getHabilidades()) + "\", " + j.getUsuario_jornada().getNivel_asistentes().get(j.jornada) + ", " + j.getUsuario_jornada().getNivel_juveniles().get(j.getJornada()) + ", " + j.isEntrenamiento_avanzado() + ", \"" + j.getUsuario_jornada().getTipo_entrenamiento(0).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(1).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(2).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(3).get(j.jornada) + "\")'>+</div>";
				}
			}

			// Puntos de entrenamientos efectivos - puntos de entrenamiento necesitados -> lo acumulamos en el siguiente entrenamiento
			float resto = 0F;
			int edad_resto = 0;
			for (Entrenamiento entrenamiento : entrenamientos) {
				try {
					Usuario usuarioEntrenamiento = entrenamiento.jornadas.get(0).getUsuario_jornada();
					float suma = entrenamiento.getPuntos(edad, habilidad);
					float exponente_edad = edad - 16;
					float exponente_habilidad = entrenamiento.valor_habilidad - habilidad.getFactor(usuarioEntrenamiento);
					int prediccion = habilidad == TIPO_ENTRENAMIENTO.Condicion ? 80 : (int)Math.round(getTalento_medio()
							* Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), exponente_edad)
							* Math.pow(usuarioEntrenamiento.getFactor_habilidad(), exponente_habilidad)
							* FACTOR_TALENTO * usuarioEntrenamiento.getFactor_talento());
					
					if (entrenamiento.jornadas.get(0).getEdad() >= edad && entrenamiento.jornadas.get(entrenamiento.jornadas.size() - 1).getEdad() <= edad) {
						String valor = Util.getTexto(usuario.getLocale(), "skills.skill" + entrenamiento.valor_habilidad + gender);
						salida += "<div>" + valor + "<br/><div class='" + (entrenamiento.abierto_izq || entrenamiento.jornadas.get(entrenamiento.jornadas.size() - 1).getEdad() != edad ? "abierto_izq" : "") + " " + (entrenamiento.abierto_der || entrenamiento.jornadas.get(0).getEdad() != edad ? "abierto_der" : "") + "'>";
	
						// Recorremos las jornadas en orden inverso, ya que es así como están almacenadas
						for (int i = entrenamiento.jornadas.size() - 1; i >= 0; i--) {
							Jugador j = entrenamiento.jornadas.get(i);
							if (j.getEdad() == edad) {
								Float f = entrenamiento.puntos_entrenamiento.get(i);
								if (entrenamiento.editable) {
									Jugador entrenador = j.getUsuario_jornada().getEntrenador_principal().get(j.jornada);
									BigDecimal asistentes = j.getUsuario_jornada().getNivel_asistentes().get(j.jornada);
									BigDecimal juveniles = j.getUsuario_jornada().getNivel_juveniles().get(j.jornada);

									if (j.getJornada() < AsistenteBO.JORNADA_NUEVO_ENTRENO) {
										salida += "<span onclick='entrenamiento_click($(this), \"" + Util.escapeJS(nombre) + "\", " + j.minutos + ", " + j.lesion + ", " + j.jornada + ", \"" + (j.demarcacion_entrenamiento == null ? "" : j.demarcacion_entrenamiento) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(0).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getDemarcacion().get(j.jornada) + "\", " + pid + ", " + entrenamiento.valor_habilidad + ", " + habilidad.ordinal() + ", false, \"" + (entrenador == null ? "" : entrenador.getHabilidades()) + "\", " + asistentes + ", " + juveniles + ")' ";
									} else {
										salida += "<span onclick='entrenamiento_click($(this), \"" + Util.escapeJS(nombre) + "\", " + j.minutos + ", " + j.lesion + ", " + j.jornada + ", \"" + (j.demarcacion_entrenamiento == null ? "" : j.demarcacion_entrenamiento) + "\", null, null, " + pid + ", " + entrenamiento.valor_habilidad + ", " + habilidad.ordinal() + ", false, \"" + (entrenador == null ? "" : entrenador.getHabilidades()) + "\", " + asistentes + ", " + juveniles + ", " + j.isEntrenamiento_avanzado() + ", \"" + j.getUsuario_jornada().getTipo_entrenamiento(0).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(1).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(2).get(j.jornada) + "\", \"" + j.getUsuario_jornada().getTipo_entrenamiento(3).get(j.jornada) + "\")' ";
									}
									if (f == 0f) {
										salida += "class='perdido' title='0'>&nbsp;";
									} else if (f <= AsistenteBO.LIMITE_ENTRENAMIENTO_RESIDUAL) {
										salida += "class='residual' title='" + f.intValue() + "'>&nbsp;";
									} else if (f <= AsistenteBO.LIMITE_ENTRENAMIENTO_FORMACION) {
										salida += "class='medio' title='" + f.intValue() + "' style='width: " + (f/10f + 10f) + "px'>" + f.intValue();
									} else {
										salida += "class='normal' title='" + f.intValue() + "' style='width: " + (f/10f + 10f) + "px'>" + f.intValue();
									}
									salida += "</span>";
								} else {
									salida += "<span>&nbsp;</span>";
								}
							}
						}

						salida += "</div><br/>(" + (int)(suma + resto * Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), edad - edad_resto)) + " / " + prediccion + ")</div>";
					}

					if (habilidad != TIPO_ENTRENAMIENTO.Condicion) {
						float resto_actual = resto * (float)Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), entrenamiento.jornadas.get(0).getEdad() - edad_resto);
						resto = suma + resto_actual > prediccion ? suma + resto_actual - prediccion : 0F;
						// Limito el resto a los puntos de entrenamiento del último entrenamiento
						// NOTA: como el resto va aumentando en función de los años cumplidos, tengo que hacer lo mismo con los puntos del último entrenamiento
						float equivalente_ultimo_entrenamiento = entrenamiento.puntos_entrenamiento.get(0) * (float)Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), entrenamiento.jornadas.get(0).getEdad() - edad_resto);
						resto = Math.min(resto, equivalente_ultimo_entrenamiento);
						edad_resto = entrenamiento.jornadas.get(0).getEdad();
					}
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
		}
		
		return salida;
	}
	
	// Añade jugadores recursivamente hasta rellenar las jornadas faltantes entre la actual y la del original
	public void anyadir_original(Jugador j) {
		if (j != null) {
			if (jornada - j.getJornada() > 1) {
				// Si el original existe y es de la semana anterior, le pasamos al jugador
				if (original != null && jornada - original.getJornada() == 1) {
					original.anyadir_original(j);
				} else {
					// Copiamos los valores del anterior, ya que no sabemos si han variado
					original = new Jugador(j);
					original.setJornada(jornada - 1);
					original.setDemarcacion_entrenamiento(j.getDemarcacion_entrenamiento());
					
					// La edad del snapshot anterior es la del último entrenamiento completado.
					original.setEdad(Integer.valueOf(getEdadEntrenamiento()));
		
					original.anyadir_original(j);
				}
			} else {
				original = j;
				original.setEdad(Integer.valueOf(getEdadEntrenamiento()));
			}
		}
	}


	/**
	 * Merges two snapshot chains without synthesizing missing weeks. This is
	 * used when a player returns to an account: the gap belongs to another club
	 * and must not be represented as training performed by this account.
	 * When both chains contain the same round, the receiver's snapshot wins.
	 */
	public void fusionar_historial_sin_rellenar(Jugador historico) {
		if (historico == null || historico == this) return;
		List<Jugador> actuales = recoger_cadena_ordenada(this);
		List<Jugador> anteriores = recoger_cadena_ordenada(historico);
		List<Jugador> fusion = new ArrayList<Jugador>(actuales.size() + anteriores.size());
		int i = 0, j = 0;
		while (i < actuales.size() || j < anteriores.size()) {
			if (i >= actuales.size()) {
				fusion.add(anteriores.get(j++));
			} else if (j >= anteriores.size()) {
				fusion.add(actuales.get(i++));
			} else {
				Jugador actual = actuales.get(i);
				Jugador anterior = anteriores.get(j);
				int rondaActual = actual.getJornada().intValue();
				int rondaAnterior = anterior.getJornada().intValue();
				if (rondaActual > rondaAnterior) {
					fusion.add(actual);
					i++;
				} else if (rondaActual < rondaAnterior) {
					fusion.add(anterior);
					j++;
				} else {
					fusion.add(actual);
					i++;
					j++;
				}
			}
		}
		for (int n = 0; n < fusion.size(); n++) {
			Jugador siguiente = n + 1 < fusion.size() ? fusion.get(n + 1) : null;
			fusion.get(n).original = siguiente;
			fusion.get(n).originalCompartido = false;
			fusion.get(n).total_entrenamientos_cerca2 = null;
		}
	}

	private static List<Jugador> recoger_cadena_ordenada(Jugador raiz) {
		List<Jugador> resultado = new ArrayList<Jugador>();
		IdentityHashMap<Jugador, Boolean> visitados = new IdentityHashMap<Jugador, Boolean>();
		int jornadaAnterior = Integer.MAX_VALUE;
		for (Jugador cursor = raiz; cursor != null; cursor = cursor.original) {
			if (visitados.put(cursor, Boolean.TRUE) != null) {
				throw new IllegalStateException("Ciclo en el histórico del jugador " + raiz.getPid());
			}
			if (cursor.getJornada() == null || cursor.getJornada().intValue() >= jornadaAnterior) {
				throw new IllegalStateException("Histórico desordenado al fusionar el jugador " + raiz.getPid());
			}
			jornadaAnterior = cursor.getJornada().intValue();
			resultado.add(cursor);
		}
		return resultado;
	}

	public Jugador buscar_jornada(int jornada) {
		if (this.jornada == jornada) {
			return this;
		} else if (this.jornada < jornada || original == null) {
			return null;
		} else {
			return original.buscar_jornada(jornada);
		}
	}

	// Devuelve el nivel medio (entrenador)
	// Calculo una cota superior y una inferior y devuelvo la media
	// El máximo nivel que devuelva será 16.5
	public BigDecimal getNivel_entrenador() {
		BigDecimal nivel = new BigDecimal(forma);
		BigDecimal media = new BigDecimal(condicion + rapidez + tecnica + pases + porteria + defensa + creacion + anotacion).divide(new BigDecimal(8));
		BigDecimal cota_inferior = media.max(nivel);
		BigDecimal cota_superior = media.add(BigDecimal.ONE).min(nivel.add(BigDecimal.ONE));
		
		return cota_superior.add(cota_inferior).divide(new BigDecimal(2));
	}

/*	public void calcular_entrenamiento(Usuario usuario) {
		for (TIPO_ENTRENAMIENTO habilidad : TIPO_ENTRENAMIENTO.values()) {
			Integer valor = getValor_habilidad(habilidad);
	
			if (valor != null && original != null) {
				for (int edad = getMin_edad(); edad <= this.edad; edad++) {
					// Obtenemos los entrenamientos de la temporada
					Entrenamiento entrenamiento_act = new Entrenamiento(getValor_habilidad(habilidad));
					List<Entrenamiento> entrenamientos = original.getEntrenamientosTemporada(usuario, habilidad, edad, entrenamiento_act);
					Collections.reverse(entrenamientos);
					
					if (entrenamientos.size() > 0) {
						// Comprobamos si se cerr� el �ltimo entrenamiento de la temporada anterior
						total_entrenamientos.put(edad + "_" + habilidad, entrenamientos);

						List<Entrenamiento> entrenamientos_pretemporada = total_entrenamientos.get((edad - 1) + "_" + habilidad);
						if (entrenamientos_pretemporada != null && !entrenamientos_pretemporada.get(entrenamientos_pretemporada.size() - 1).abierto_der) {
							entrenamientos.get(0).abierto_izq = false;
						}
					}
				}
			}
		}
	}
*/
	public void calcular_entrenamiento2() {
		for (TIPO_ENTRENAMIENTO habilidad : TIPO_ENTRENAMIENTO.values()) {
			Integer valor = getValor_habilidad(habilidad);
	
			if (valor != null) {
				// Obtenemos los entrenamientos de la habilidad
				Entrenamiento entrenamiento_act = new Entrenamiento(getValor_habilidad(habilidad));
				List<Entrenamiento> entrenamientos = original == null ? new ArrayList<Entrenamiento>() : original.getEntrenamientosTemporada2(habilidad, entrenamiento_act);
				Collections.reverse(entrenamientos);
//System.out.println(nombre + " " + entrenamientos.size());				
				// Si el último entrenamiento está cerrado, añadimos un entrenamiento vacío
				if (entrenamientos.size() == 0 || !entrenamientos.get(entrenamientos.size() - 1).abierto_der) {
					Entrenamiento actual = new Entrenamiento(valor);
					actual.abierto_izq = entrenamientos.size() == 0;
					actual.jornadas.add(this);
					actual.puntos_entrenamiento.add(0f);
					actual.editable = false;
					entrenamientos.add(actual);
				}
				
				total_entrenamientos2.put(habilidad, entrenamientos);
			}
		}
		calcular_entrenamiento_cerca2_desde_cadena();
	}

	/**
	 * Prepares only completed snapshots that can contribute to the current skill level.
	 * Input lists are ordered newest-first and contain no former-club snapshots.
	 */
	public void calcular_entrenamiento_cerca2(HashMap<TIPO_ENTRENAMIENTO, List<Jugador>> snapshotsPorHabilidad) {
		total_entrenamientos_cerca2 = new HashMap<TIPO_ENTRENAMIENTO, List<Entrenamiento>>();
		if (snapshotsPorHabilidad == null) return;
		for (TIPO_ENTRENAMIENTO habilidad : TIPO_ENTRENAMIENTO.values()) {
			Integer valorActual = getValor_habilidad(habilidad);
			if (valorActual == null || (habilidad == TIPO_ENTRENAMIENTO.Condicion
					? valorActual.intValue() >= 11 : valorActual.intValue() >= 18)) continue;
			List<Jugador> snapshots = snapshotsPorHabilidad.get(habilidad);
			if (snapshots == null || snapshots.isEmpty()) continue;
			List<Entrenamiento> grupos = new ArrayList<Entrenamiento>();
			Entrenamiento actual = new Entrenamiento(valorActual.intValue());
			for (Jugador snapshot : snapshots) {
				if (snapshot == null) continue;
				Integer nivel = snapshot.getValor_habilidad(habilidad);
				if (nivel == null) continue;
				if (nivel.intValue() < valorActual.intValue()) break;
				float puntos = snapshot.lesion != null && snapshot.lesion.intValue() > 7
						|| snapshot.minutos == null ? 0f : snapshot.getMinutos_entrenamiento(habilidad);
				if (actual.valor_habilidad == nivel.intValue()) {
					actual.jornadas.add(snapshot);
					actual.puntos_entrenamiento.add(Float.valueOf(puntos));
				} else {
					actual.abierto_izq = false;
					if (!actual.jornadas.isEmpty()) grupos.add(actual);
					actual = new Entrenamiento(nivel.intValue());
					actual.abierto_der = false;
					actual.jornadas.add(snapshot);
					actual.puntos_entrenamiento.add(Float.valueOf(puntos));
				}
			}
			if (!actual.jornadas.isEmpty()) grupos.add(actual);
			Collections.reverse(grupos);
			if (!grupos.isEmpty()) total_entrenamientos_cerca2.put(habilidad, grupos);
		}
	}

	private void calcular_entrenamiento_cerca2_desde_cadena() {
		HashMap<TIPO_ENTRENAMIENTO, List<Jugador>> snapshotsPorHabilidad =
				new HashMap<TIPO_ENTRENAMIENTO, List<Jugador>>();
		for (TIPO_ENTRENAMIENTO habilidad : TIPO_ENTRENAMIENTO.values()) {
			Integer valorActual = getValor_habilidad(habilidad);
			if (valorActual == null) continue;
			List<Jugador> snapshots = new ArrayList<Jugador>();
			Jugador cursor = originalCompartido ? null : original;
			while (cursor != null) {
				Integer nivel = cursor.getValor_habilidad(habilidad);
				if (nivel != null) {
					if (nivel.intValue() < valorActual.intValue()) break;
					snapshots.add(cursor);
				}
				if (cursor.originalCompartido) break;
				cursor = cursor.original;
			}
			snapshotsPorHabilidad.put(habilidad, snapshots);
		}
		calcular_entrenamiento_cerca2(snapshotsPorHabilidad);
	}

	public void calcular_talento2() {
		talento_min = 0d;
		talento_max = 7d;

		for (TIPO_ENTRENAMIENTO habilidad : TIPO_ENTRENAMIENTO.values()) {
			if (habilidad != TIPO_ENTRENAMIENTO.Condicion) {
				List<Entrenamiento> entrenamientos = total_entrenamientos2.get(habilidad);
				if (entrenamientos != null) {
					int max = entrenamientos.size();
					for (int n = entrenamientos.size() - 1; n >= 0; n--) {
						// No contamos los entrenamientos a partir de los 28 porque ya no son fiables
						if (entrenamientos.get(n).jornadas.get(0).edad >= 28) {
							max--;
						} else {
							break;
						}
					}
					
					// Hacemos todas las combinaciones posibles de entrenamientos consecutivos
					for (int i = 0; i < max; i++) {
						for (int j = i; j < max; j++) {
							// Talento máximo
							//----------------
							// Sumamos de más, es decir, incluimos los entrenamientos inicial y final (que propiciaron las subidas)
	
							if (j > i && !entrenamientos.get(j).abierto_der) {
								// Del primer entrenamiento (i) solo nos interesa la última jornada, la de la subida
								Entrenamiento e = entrenamientos.get(i);
								float exponente_edad = e.jornadas.get(0).edad - 16;
								Usuario usuarioEntrenamiento = e.jornadas.get(0).getUsuario_jornada();
								float exponente_habilidad = e.valor_habilidad - habilidad.getFactor(usuarioEntrenamiento);
								// El entrenamiento que propicia la subida lo cuento como un valor intermedio entre ambos niveles de la habilidad (este y el siguiente, de ahí el +0.5)
								// 25/08/2023: lo descarto. En niveles bajos podría causar un error incomprensible para el usuario
								// En su lugar le sumno 1 ya que lo contamos como que todo lo entrenado cuenta para la siguiente subida
								//exponente_habilidad += 0.5F;
								exponente_habilidad += 1F;
								float pe = (float) (e.puntos_entrenamiento.get(0) * Math.pow(usuarioEntrenamiento.getFactor_edad(habilidad), -exponente_edad)
										* Math.pow(usuarioEntrenamiento.getFactor_habilidad(), -exponente_habilidad)
										/ (FACTOR_TALENTO * usuarioEntrenamiento.getFactor_talento()));	// 180 / 45 = 4
	
								for (int k = i + 1; k <= j; k++) {
									pe += entrenamientos.get(k).getPuntos(habilidad, true);
								}
	
								double media = pe / (j - i); 
								if (media < talento_max) {
									talento_max = media;
								}
							}
	
							// Talento mínimo
							//----------------
							// Sumamos solo lo seguro, es decir, excluimos el entrenamiento inicial y final
	
							{
								float pe = 0F;
		
								for (int k = i; k < j; k++) {
									pe += entrenamientos.get(k).getPuntos(habilidad, true);
								}
								
								pe += entrenamientos.get(j).getPuntos(habilidad, entrenamientos.get(j).abierto_der);
		
								double media = pe / (j - i + 1);
								if (media > talento_min) {
									talento_min = media;
								}
							}
						}
					}
				}
			}
		}
		// Near-POP prediction depends on talent; rebuild it after estimating the bounds.
		calcular_entrenamiento_cerca2_desde_cadena();
		//System.out.println(nombre + " >> " + talento_min + " " + talento_max);
	}
	
/*	public void calcular_talento() {
		talento_min = 0.0f;
		talento_max = 7.0f;

		for (TIPO_ENTRENAMIENTO habilidad : TIPO_ENTRENAMIENTO.values()) {
			if (habilidad != TIPO_ENTRENAMIENTO.Condicion) {
				// Número de subidas que llevamos para ir dividiendo el talento acumulado entre ellas
				// Empezamos por cero (desde el principio), y luego nos vamos saltando subidas para hacer todas las combinaciones posibles
				for (int subida_inicial = 0; subida_inicial >= (getMin_edad() - this.edad); subida_inicial--) {
					int num_subidas = subida_inicial;
					float talento_min_acumulado = 0f;
					float talento_max_acumulado = 0f;
					int valor_anterior = -1;
					
					for (int edad = getMin_edad(); edad <= this.edad; edad++) {
						List<Entrenamiento> entrenamientos = total_entrenamientos.get(edad + "_" + habilidad);
						if (entrenamientos != null) {
							for (Entrenamiento e : entrenamientos) {
								// Si la habilidad no ha bajado de valor
								if (e.valor_habilidad >= valor_anterior) {
									float exponente_edad = edad - 16;
									float exponente_habilidad = e.valor_habilidad - (habilidad == TIPO_ENTRENAMIENTO.Rapidez || habilidad == TIPO_ENTRENAMIENTO.Anotacion ? FACTOR_RAP_ANO : 6);
									float talento = (float) (Util.sumar(e.puntos_entrenamiento) * Math.pow(BASE_TALENTO_EDAD, -exponente_edad) * Math.pow(BASE_TALENTO_HABILIDAD, -exponente_habilidad) / FACTOR_TALENTO);	// 180 / 45 = 4
									float resta = (float) (e.puntos_entrenamiento.get(0) * Math.pow(BASE_TALENTO_EDAD, -exponente_edad) * Math.pow(BASE_TALENTO_HABILIDAD, -exponente_habilidad) / FACTOR_TALENTO);
		
									if (num_subidas == 0 && !e.abierto_der) {
										// Si el 1er entrenamiento est� cerrado por la derecha, restamos el �ltimo entrenamiento para comnprobar el talento m�nimo
										if (talento - resta > talento_min) {
											talento_min = talento - resta;
										}
										
										talento_min_acumulado = 0f;
										talento_max_acumulado = (float) (e.puntos_entrenamiento.get(0) * Math.pow(BASE_TALENTO_HABILIDAD, 1 - exponente_edad) * Math.pow(BASE_TALENTO_HABILIDAD, 1 - exponente_habilidad) / FACTOR_TALENTO);
									} else if (num_subidas > 0) {
										talento_min_acumulado += talento;
										talento_max_acumulado += talento;
		
										if (!e.abierto_der) {
											talento_min_acumulado -= resta;
										}
		
										if (talento_min_acumulado / num_subidas > talento_min) {
											talento_min = talento_min_acumulado / num_subidas;
										}
										if (!e.abierto_der && talento_max_acumulado / num_subidas < talento_max) {
											talento_max = talento_max_acumulado / num_subidas;
										}
		
										if (!e.abierto_der) {
											talento_min_acumulado += resta;
										}
									} else if (num_subidas == 0) {
										// Sin subidas, sin cerrar por la derecha
										if (talento > talento_min) {
											talento_min = talento;
										}
									}
									
									if (!e.abierto_der) {
										num_subidas++;
									}
								}
								
								valor_anterior = e.valor_habilidad;
							}
						}
					}
				}
			}
		}
	}
*/
	public int getNum_jornadas() {
		return original == null ? 1 : jornada - original.getPrimera_jornada() + 1;
	}

	public int getPrimera_jornada() {
		return original == null ? jornada : original.getPrimera_jornada();
	}

	public String getDatos_grafica_valor() {
		return valor == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "players.original_value"), this, null) {
			@Override
			public Float getValor(Jugador j) {
				BigDecimal val = j.getValor_pais();
				return val == null ? null : val.floatValue();
			}
		},new Dataset(BLUE, BLUE + "55", Util.getTexto(usuario.getLocale(), "players.top_value"), this, null) {
			@Override
			public Float getValor(Jugador j) {
				BigDecimal val = j.getValor_pais();
				return val == null || j.forma == null ? null : val.divide(new BigDecimal(0.55F + (j.forma/18F) * 0.45F), RoundingMode.FLOOR).floatValue();
			}
		}}, null, Util.getTexto(getUsuario().getLocale(), "skills.value") + " - " + nombre);
	}

	public String getDatos_grafica_forma() {
		return forma == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(BLUE, BLUE + "55", null, this, null) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.forma);
			}
		}}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.form") + " - " + nombre);
	}

	public String getDatos_grafica_condicion() {
		return condicion == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Condicion) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.condicion);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 11F, Util.getTexto(getUsuario().getLocale(), "skills.stamina") + " - " + nombre);
	}

	public String getDatos_grafica_rapidez() {
		return rapidez == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Rapidez) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.rapidez);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.pace") + " - " + nombre);
	}

	public String getDatos_grafica_tecnica() {
		return tecnica == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Tecnica) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.tecnica);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.technique") + " - " + nombre);
	}
	
	public String getDatos_grafica_pases() {
		return pases == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Pases) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.pases);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.passing") + " - " + nombre);
	}

	public String getDatos_grafica_porteria() {
		return porteria == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Porteria) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.porteria);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.keeper") + " - " + nombre);
	}

	public String getDatos_grafica_defensa() {
		return defensa == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Defensa) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.defensa);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.defender") + " - " + nombre);
	}
	
	public String getDatos_grafica_creacion() {
		return creacion == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Creacion) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.creacion);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.playmaker") + " - " + nombre);
	}

	public String getDatos_grafica_anotacion() {
		return anotacion == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(null, null, null, this, TIPO_ENTRENAMIENTO.Anotacion) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.anotacion);
			}
		},	crearDataset(GREEN, GREEN + "55", Util.getTexto(usuario.getLocale(), "training.advanced_training")),
			crearDataset(ORANGE, ORANGE + "55", Util.getTexto(usuario.getLocale(), "training.formation_training")),
			crearDataset(RED, RED + "55", Util.getTexto(usuario.getLocale(), "training.general_training"))
		}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.striker") + " - " + nombre);
	}

	public String getDatos_grafica_suma_habilidades() {
		return getDatos_grafica_suma_habilidades(grupoJugador);
	}

	public String getDatos_grafica_suma_habilidades(GrupoJugador grupoActual) {
		return anotacion == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(BLUE, BLUE + "55", null, this, null) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(getSuma_habilidades(j, grupoActual));
			}
		}}, null, Util.getTexto(getUsuario().getLocale(), "skills.sumskills") + " - " + nombre);
	}

	public String getDatos_grafica_suma_habilidades(DEMARCACION_ASISTENTE demarcacionActual) {
		return anotacion == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(BLUE, BLUE + "55", null, this, null) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(getSuma_habilidades(j, demarcacionActual));
			}
		}}, null, Util.getTexto(getUsuario().getLocale(), "skills.sumskills") + " - " + nombre);
	}

	public String getDatos_grafica_experiencia() {
		return experiencia == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(BLUE, BLUE + "55", null, this, null) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.experiencia);
			}
		}}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.experience") + " - " + nombre);
	}

	public String getDatos_grafica_disciplina_tactica() {
		return disciplina_tactica == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(BLUE, BLUE + "55", null, this, null) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.disciplina_tactica);
			}
		}}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.tactical_discipline") + " - " + nombre);
	}

	public String getDatos_grafica_trabajo_en_equipo() {
		return trabajo_en_equipo == null ? "null" : getDatos_graficas(new Dataset[] {new Dataset(BLUE, BLUE + "55", null, this, null) {
			@Override
			public Float getValor(Jugador j) {
				return Util.integerToFloat(j.trabajo_en_equipo);
			}
		}}, 18F, Util.getTexto(getUsuario().getLocale(), "skills.team_work") + " - " + nombre);
	}

	public String getDatos_graficas(Dataset[] datasets, Float max_valor, String titulo) {
		float max_valor2 = 0;

		String resp = "{ \"datasets\":[";
		for (int i = 0; i < datasets.length; i++) {
			resp += "{ \"data\": " + datasets[i].data.toString() + ", "
				+ "\"labels\": " + datasets[i].labels.toString() + ", "
				+ "\"borderColor\": " + datasets[i].borderColor.toString() + ", "
				+ "\"backgroundColor\": " + datasets[i].backgroundColor + ", "
				+ "\"label\": " + datasets[i].label
				+ " }";
			if (i < datasets.length - 1) {
				resp += ",";
			}
			max_valor2 = Math.max(max_valor2, datasets[i].max_valor);
		}
		resp +=	"],"
				+ "\"max_valor\": " + (max_valor != null ? max_valor : max_valor2) + ","
				+ "\"titulo\": \"" + titulo + "\"}";
		
		return resp;
	}

	private String getColor_entrenamiento(TIPO_ENTRENAMIENTO entrenamiento) {
		// NOTA: Ojo con las selecciones
		Usuario usuarioEntrenamiento = getUsuario_jornada();
		HashMap<Integer, TIPO_ENTRENAMIENTO> hm = demarcacion_entrenamiento == null ? null
				: usuarioEntrenamiento.getTipo_entrenamiento(jornada < AsistenteBO.JORNADA_NUEVO_ENTRENO ? 0 : demarcacion_entrenamiento.ordinal());
		// National-team snapshots contain skill history but no club training
		// intensity. A null value means that training effectiveness is unknown,
		// so render the point neutrally instead of unboxing null in the calculation.
		if (entrenamiento == null || hm == null || lesion != null && lesion > 7 || minutos == null) {
			return GRAY;
		}
		float minutosEntrenamiento = getMinutos_entrenamiento(entrenamiento);
		if (minutosEntrenamiento == 0f) {
			return GRAY;
		} else if (hm.get(jornada) == entrenamiento) {
			if (minutosEntrenamiento <= AsistenteBO.LIMITE_ENTRENAMIENTO_RESIDUAL) {
				return RED;
			} else if (minutosEntrenamiento <= AsistenteBO.LIMITE_ENTRENAMIENTO_FORMACION) {
				return ORANGE;
			} else {
				return GREEN;
			}
		} else {
			return RED;
		}
	}
	
	public String getColor_demarcacion() {
		if (demarcacion != null) {
			switch (demarcacion) {
				case GK: return "SkyBlue";
				case DEF: return "lightgreen";
				case MID: return "orange";
				case ATT: return "salmon";
				default: break;
			}
		}
		return "silver";
	}

	public void insertar_inicio(Jugador j) {
		if (original == null) {
			original = j;
			j.setJornada(jornada - 1);
			// Si comparo con la jornada 15, a la semana 0 se le resta un a�o. �Por qu�? Pues no lo s� pero as� funciona bien
			j.setEdad(Integer.valueOf(getEdadEntrenamiento()));
			j.setValor(valor);
			j.setCondicion(condicion);
			j.setRapidez(rapidez);
			j.setTecnica(tecnica);
			j.setPases(pases);
			j.setPorteria(porteria);
			j.setDefensa(defensa);
			j.setCreacion(creacion);
			j.setAnotacion(anotacion);
		} else {
			original.insertar_inicio(j);
		}
	}

	// Resetea los minutos desde la última actualización
	// y actualizo la demarcación en jornadas posteriores a la de la última actualización
	public void prepararacion_entrenamiento(DEMARCACION demarcacion, boolean avanzado) {
		if (jornada >= usuario.getDef_jornada()) {
			minutos = avanzado ? 50f : 0F;
			if (demarcacion != null) {
				demarcacion_entrenamiento = demarcacion;
				entrenamiento_avanzado = avanzado;
			}
			if (original != null) {
				original.prepararacion_entrenamiento(demarcacion_entrenamiento, entrenamiento_avanzado);
			}
		}
	}

	// Añade una línea a las notas del jugador
	public void addNotas(String notas) {
		if (notas != null) {
			this.notas = Util.dateToString(new Date()) + ": " + notas + (this.notas == null ? "" : "\n" + this.notas);
		}
	}

	/** CAMPOS CALCULADOS **/

	private int sumskills(int factor_rapidez, int factor_tecnica, int factor_pases, int factor_porteria, int factor_defensa, int factor_creacion, int factor_anotacion) {
		int valor_rapidez = Util.invl(rapidez);
		int valor_tecnica = Util.invl(tecnica);
		int valor_pases = Util.invl(pases);
		int valor_porteria = Util.invl(porteria);
		int valor_defensa = Util.invl(defensa);
		int valor_creacion = Util.invl(creacion);
		int valor_anotacion = Util.invl(anotacion);
		int suma_ponderada = valor_rapidez * factor_rapidez + valor_tecnica * factor_tecnica
				+ valor_pases * factor_pases + valor_porteria * factor_porteria
				+ valor_defensa * factor_defensa + valor_creacion * factor_creacion
				+ valor_anotacion * factor_anotacion;
		int resultado = suma_ponderada / 100;

		return resultado;
	}
	public Integer getSuma_habilidades() {
		return grupoJugador == null ? getSuma_habilidades(this, demarcacion)
				: getSuma_habilidades(this, grupoJugador);
	}

	private Integer getSuma_habilidades(Jugador snapshot, GrupoJugador grupoActual) {
		if (grupoActual != null && !grupoActual.isDefault()) {
			int resultado = snapshot.sumskills(grupoActual.getSumskillRapidez(), grupoActual.getSumskillTecnica(),
					grupoActual.getSumskillPases(), grupoActual.getSumskillPorteria(),
					grupoActual.getSumskillDefensa(), grupoActual.getSumskillCreacion(),
					grupoActual.getSumskillAnotacion());
			System.out.println("[sumskills] SNAPSHOT pid=" + snapshot.getPid()
					+ " round=" + snapshot.getJornada()
					+ " groupId=" + grupoActual.getId()
					+ " group=" + grupoActual.getName()
					+ " pace=" + snapshot.getRapidez() + "x" + grupoActual.getSumskillRapidez()
					+ " technique=" + snapshot.getTecnica() + "x" + grupoActual.getSumskillTecnica()
					+ " passing=" + snapshot.getPases() + "x" + grupoActual.getSumskillPases()
					+ " keeper=" + snapshot.getPorteria() + "x" + grupoActual.getSumskillPorteria()
					+ " defending=" + snapshot.getDefensa() + "x" + grupoActual.getSumskillDefensa()
					+ " playmaking=" + snapshot.getCreacion() + "x" + grupoActual.getSumskillCreacion()
					+ " striker=" + snapshot.getAnotacion() + "x" + grupoActual.getSumskillAnotacion()
					+ " result=" + resultado);
			return resultado;
		}
		DEMARCACION_ASISTENTE demarcacionActual = null;
		if (grupoActual != null && grupoActual.getCode() != null) {
			try {
				demarcacionActual = DEMARCACION_ASISTENTE.valueOf(grupoActual.getCode());
			} catch (IllegalArgumentException ignored) {
				// Non-positional built-in groups retain neutral 100% weights.
			}
		}
		if (demarcacionActual == null) demarcacionActual = demarcacion;
		return getSuma_habilidades(snapshot, demarcacionActual);
	}

	/**
	 * Calculates the supplied snapshot using the current assistant demarcation
	 * and the current user's sumskill factors.
	 */
	private Integer getSuma_habilidades(Jugador snapshot, DEMARCACION_ASISTENTE demarcacionActual) {
		int factorRapidez = 100;
		int factorTecnica = 100;
		int factorPases = 100;
		int factorPorteria = 100;
		int factorDefensa = 100;
		int factorCreacion = 100;
		int factorAnotacion = 100;
		if (demarcacionActual != null && usuario != null) {
			switch (demarcacionActual) {
				case GK:
					factorRapidez = usuario.getSumskills_gk_rapidez(); factorTecnica = usuario.getSumskills_gk_tecnica();
					factorPases = usuario.getSumskills_gk_pases(); factorPorteria = usuario.getSumskills_gk_porteria();
					factorDefensa = usuario.getSumskills_gk_defensa(); factorCreacion = usuario.getSumskills_gk_creacion();
					factorAnotacion = usuario.getSumskills_gk_anotacion(); break;
				case DEF:
					factorRapidez = usuario.getSumskills_def_rapidez(); factorTecnica = usuario.getSumskills_def_tecnica();
					factorPases = usuario.getSumskills_def_pases(); factorPorteria = usuario.getSumskills_def_porteria();
					factorDefensa = usuario.getSumskills_def_defensa(); factorCreacion = usuario.getSumskills_def_creacion();
					factorAnotacion = usuario.getSumskills_def_anotacion(); break;
				case MID:
					factorRapidez = usuario.getSumskills_mid_rapidez(); factorTecnica = usuario.getSumskills_mid_tecnica();
					factorPases = usuario.getSumskills_mid_pases(); factorPorteria = usuario.getSumskills_mid_porteria();
					factorDefensa = usuario.getSumskills_mid_defensa(); factorCreacion = usuario.getSumskills_mid_creacion();
					factorAnotacion = usuario.getSumskills_mid_anotacion(); break;
				case ATT:
					factorRapidez = usuario.getSumskills_att_rapidez(); factorTecnica = usuario.getSumskills_att_tecnica();
					factorPases = usuario.getSumskills_att_pases(); factorPorteria = usuario.getSumskills_att_porteria();
					factorDefensa = usuario.getSumskills_att_defensa(); factorCreacion = usuario.getSumskills_att_creacion();
					factorAnotacion = usuario.getSumskills_att_anotacion(); break;
				default: break;
			}
		}
		int weightedSum = Util.invl(snapshot.rapidez) * factorRapidez
				+ Util.invl(snapshot.tecnica) * factorTecnica
				+ Util.invl(snapshot.pases) * factorPases
				+ Util.invl(snapshot.porteria) * factorPorteria
				+ Util.invl(snapshot.defensa) * factorDefensa
				+ Util.invl(snapshot.creacion) * factorCreacion
				+ Util.invl(snapshot.anotacion) * factorAnotacion;
		int resultado = snapshot.sumskills(factorRapidez, factorTecnica, factorPases, factorPorteria,
				factorDefensa, factorCreacion, factorAnotacion);
		System.out.println("[sumskills] SNAPSHOT pid=" + snapshot.getPid()
				+ " round=" + snapshot.getJornada()
				+ " date=" + snapshot.getFecha()
				+ " demarcacion=" + demarcacionActual
				+ " pace=" + snapshot.getRapidez() + "x" + factorRapidez
				+ " technique=" + snapshot.getTecnica() + "x" + factorTecnica
				+ " passing=" + snapshot.getPases() + "x" + factorPases
				+ " keeper=" + snapshot.getPorteria() + "x" + factorPorteria
				+ " defending=" + snapshot.getDefensa() + "x" + factorDefensa
				+ " playmaking=" + snapshot.getCreacion() + "x" + factorCreacion
				+ " striker=" + snapshot.getAnotacion() + "x" + factorAnotacion
				+ " weightedSum=" + weightedSum + " result=" + resultado);
		return resultado;
	}

	public String getStr_bbcode() {
		try {
			return "[b][pid=" + pid + "]" + nombre + "[/pid][/b], " + Util.getTexto(usuario.getLocale(), "skills.age").toLowerCase() + ": [b]" + edad + "[/b]\n" +
					Util.getTexto(usuario.getLocale(), "common.club") + ": [tid=" + tid + "]" + equipo + "[/tid], " + Util.getTexto(usuario.getLocale(), "common.country").toLowerCase() + ": [url=country/ID_country/" + pais + "]" + NtdbBO.paises[pais - 1] + "[/url]\n" +
					Util.getTexto(usuario.getLocale(), "skills.value").toLowerCase() + ": " + getValor_bbcode() + ", " + Util.getTexto(usuario.getLocale(), "skills.wage").toLowerCase() + ": [money=" + usuario.getCountryID() + "]" + getSalario_pais() + "[/money]\n" +
					getHabilidad_bbcode(forma, null/*original == null ? null : original.forma*/, "form", false) + " " + Util.getTexto(usuario.getLocale(), "skills.form").toLowerCase() + ", " +
					getHabilidad_bbcode(disciplina_tactica, null/*original == null ? null : original.disciplina_tactica*/, "tactical_discipline", false) + " " + Util.getTexto(usuario.getLocale(), "skills.tactical_discipline").toLowerCase() + "\n" +
					Util.getTexto(usuario.getLocale(), "skills.height").toLowerCase() + ": [b]" + altura + "[/b] cm, " + Util.getTexto(usuario.getLocale(), "skills.weight").toLowerCase() + ": [b]" + (peso/10.0) + "[/b] kg, " + Util.getTexto(usuario.getLocale(), "skills.BMI") + ": [b]" + (IMC/100.0) + "[/b]\n\n" +
	
					getHabilidad_bbcode(condicion, original == null ? null : original.condicion, "stamina", false) + " " + Util.getTexto(usuario.getLocale(), "skills.stamina").toLowerCase() + ", " +
					getHabilidad_bbcode(porteria, original == null ? null : original.porteria, "keeper", false) + " " + Util.getTexto(usuario.getLocale(), "skills.keeper").toLowerCase() + "\n" +
					getHabilidad_bbcode(rapidez, original == null ? null : original.rapidez, "pace", false) + " " + Util.getTexto(usuario.getLocale(), "skills.pace").toLowerCase() + ", " +
					getHabilidad_bbcode(defensa, original == null ? null : original.defensa, "defender", false) + " " + Util.getTexto(usuario.getLocale(), "skills.defender").toLowerCase() + "\n" +
					getHabilidad_bbcode(tecnica, original == null ? null : original.tecnica, "technique", false) + " " + Util.getTexto(usuario.getLocale(), "skills.technique").toLowerCase() + ", " +
					getHabilidad_bbcode(creacion, original == null ? null : original.creacion, "playmaker", false) + " " + Util.getTexto(usuario.getLocale(), "skills.playmaker").toLowerCase() + "\n" +
					getHabilidad_bbcode(pases, original == null ? null : original.pases, "passing", false) + " " + Util.getTexto(usuario.getLocale(), "skills.passing").toLowerCase() + ", " +
					getHabilidad_bbcode(anotacion, original == null ? null : original.anotacion, "striker", false) + " " + Util.getTexto(usuario.getLocale(), "skills.striker").toLowerCase() + "\n";
		} catch (Exception e) {
			e.printStackTrace();
			return "Missing data";
		}
	}

	// Se usa para mostrar el entrenador tanto en el entrenamiento individual como en el menú
	public String getHabilidades() {
		return getCondicion() + "," + getRapidez() + "," + getTecnica() + "," + getPases() + "," + getPorteria() + "," + getDefensa() + "," + getCreacion() + "," + getAnotacion();
	}

	@Override
	public String toString() {
		return nombre + " [" + pid + "]";
	}
	
	public BigDecimal getValor_pais() {
		if (valor == null) {
			return null;
		} else if (usuario == null || usuario.getCountryID() == null || usuario.getCountryID().equals(0)) {
			return new BigDecimal(valor);
		} else {
			// El valor está dividido por 4 por razones de compatibilidad, por eso ahora lo multiplicamos
			return new BigDecimal(valor * 4).divide(Pais.currency_rates[usuario.getCountryID() - 1], RoundingMode.FLOOR);
		}
	}

	public Integer getValor_original() {
		if (valor == null) {
			return null;
		} else if (usuario == null || usuario.getCountryID() == null || usuario.getCountryID().equals(0)) {
			return valor;
		} else {
			// El valor está en euros, calculamos el valor original
			return new BigDecimal(valor * 4).divide(Pais.currency_rates[usuario.getCountryID() - 1], RoundingMode.FLOOR).intValue();
		}
	}

	// El salario ahora está en la moneda del usuario
	// A diferencia del valor, no guardamos hist�rico, por lo que no hace falta convertir nada
	public BigDecimal getSalario_pais() {
/*		if (salario == null) {
			return null;
		} else if (usuario.getCountryID() == null || usuario.getCountryID().equals(0)) {
			return new BigDecimal(salario);
		} else {
			return new BigDecimal(salario).divide(Pais.currency_rates[usuario.getCountryID() - 1], RoundingMode.FLOOR);
		}
*/
		return salario == null ? null : new BigDecimal(salario);
	}
	
	public float getPuntos_entrenamiento() {
		if (isEntrenamiento_avanzado()) {
			return getMinutos() == 0 ? 0f : getMinutos() <= AsistenteBO.PORCENTAJE_OFICIALES_AVANZADO ? (getMinutos() - 50) * 2 : AsistenteBO.PORCENTAJE_OFICIALES + (getMinutos() - AsistenteBO.PORCENTAJE_OFICIALES_AVANZADO) * (186f - AsistenteBO.PORCENTAJE_OFICIALES) / (100f - AsistenteBO.PORCENTAJE_OFICIALES_AVANZADO);
		} else {
			return getMinutos() < AsistenteBO.PORCENTAJE_OFICIALES ? getMinutos() : AsistenteBO.PORCENTAJE_OFICIALES + (getMinutos() - AsistenteBO.PORCENTAJE_OFICIALES) * (186f - AsistenteBO.PORCENTAJE_OFICIALES) / (100f - AsistenteBO.PORCENTAJE_OFICIALES);
		}
	}


	public static float getEfectividad_entrenamiento(float puntos_entrenamiento, boolean avanzado) {
		float puntos = Math.min(186f, puntos_entrenamiento);
		if (avanzado) {
			return puntos <= AsistenteBO.PORCENTAJE_OFICIALES ? 50f + puntos * 0.5f : AsistenteBO.PORCENTAJE_OFICIALES_AVANZADO + (puntos - AsistenteBO.PORCENTAJE_OFICIALES) * (100f - AsistenteBO.PORCENTAJE_OFICIALES_AVANZADO) / (186f - AsistenteBO.PORCENTAJE_OFICIALES);
		} else {
			return puntos <= AsistenteBO.PORCENTAJE_OFICIALES ? puntos : AsistenteBO.PORCENTAJE_OFICIALES + (puntos - AsistenteBO.PORCENTAJE_OFICIALES) * (100f - AsistenteBO.PORCENTAJE_OFICIALES) / (186f - AsistenteBO.PORCENTAJE_OFICIALES);
		}
	}
	// Devuelve el usuario correspondiente en la jornada indicada
	// Si se trata de un jugador de prueba, el usuario será usuario2
	// Si se trata de un jugador traspasado, el usuario tras el traspaso será el actual y antes del traspaso será usuario2
	public Usuario getUsuario_jornada() {
		// Los jugadores de prueba siguen usando su cuenta auxiliar, sin depender
		// del consentimiento para compartir entrenamiento entre clubes.
		if (usuario2 != null && pid != null && pid.intValue() <= 0) {
			return usuario2;
		}

		// Para jugadores traspasados, el entrenamiento del antiguo club solo
		// puede consultarse antes de la jornada del traspaso y con opt-in de
		// ambos clubes. Cualquier dato incompleto falla de forma cerrada.
		boolean antesDelTraspaso = jornada != null && jornada_traspaso != null
				&& jornada.intValue() < jornada_traspaso.intValue();
		boolean jugadorReal = pid != null && pid.intValue() > 0;
		boolean consentimientoBilateral = jugadorReal && usuario != null && usuario2 != null
				&& usuario.isCompartir_entrenamiento_traspasados()
				&& usuario2.isCompartir_entrenamiento_traspasados();
		return usuario2 != null && antesDelTraspaso && consentimientoBilateral
				? usuario2 : usuario;
	}

	public List<Jugador> getLista_originales() {
		List<Jugador> lista = new ArrayList<>();
		Jugador it = original;
		while (it != null) {
			lista.add(it);
			it = it.original;
		}
		return lista;
	}
	
	//-------
	// G & S
	//-------

	/**
	 * Preserves legacy fields not understood by this version of the player model.
	 * The returned list is detached so persistence adapters cannot mutate the
	 * entity's retained source data accidentally.
	 */
	public void setCamposExtraSerializacion(List<String> campos) {
		this.campos_extra_serializacion = campos == null ? new ArrayList<String>() : new ArrayList<String>(campos);
	}

	public List<String> getCamposExtraSerializacion() {
		return new ArrayList<String>(campos_extra_serializacion);
	}

	protected boolean tiene_campos_extra_serializacion() {
		return !campos_extra_serializacion.isEmpty()
				|| (original != null && original.tiene_campos_extra_serializacion());
	}

	public Jugador getOriginal() {
		return original;
	}

	/** True when the attached original chain is external, read-only transfer history. */
	public boolean isOriginalCompartido() {
		return originalCompartido;
	}

	public void setOriginal(Jugador original) {
		// Snapshot ownership and transfer provenance are local to each real-player
		// tenure. Test players (PID <= 0) are synthetic and keep one auxiliary
		// account across their complete snapshot chain.
		this.original = original;
		this.originalCompartido = false;
		this.total_entrenamientos_cerca2 = null;
		if (original != null && pid != null && pid.intValue() <= 0) {
			original.setUsuario2(usuario2);
		}
	}

	/**
	 * Links former-club snapshots for a read-only calculation. Their owner and
	 * transfer metadata must remain untouched, and serialization must not copy
	 * this external history into the destination team's player record.
	 */
	public void setOriginalCompartido(Jugador original) {
		this.original = original;
		this.originalCompartido = original != null;
		this.total_entrenamientos_cerca2 = null;
	}

	public String getNombre() {
		return nombre;
	}
	public void setNombre(String nombre) {
		this.nombre = nombre;
	}
	public Integer getPid() {
		return pid;
	}
	public void setPid(Integer pid) {
		this.pid = pid;
	}
	public String getEquipo() {
		return equipo;
	}
	public void setEquipo(String equipo) {
		this.equipo = equipo;
	}
	public Integer getTid() {
		return tid;
	}
	public void setTid(Integer tid) {
		this.tid = tid;
	}
	public Integer getEdad() {
		return edad;
	}

	/**
	 * Edad con la que se ha realizado el último entrenamiento.
	 * El entrenamiento de la última jornada de temporada se completa antes
	 * del cumpleaños, aunque la edad actual ya esté normalizada al año nuevo.
	 */
	public int getEdadEntrenamiento() {
		if (edad == null || jornada == null) {
			return edad == null ? 0 : edad.intValue();
		}
		int ultimaJornadaTemporada = jornada.intValue() >= AsistenteBO.JORNADA_NUEVO_SISTEMA_LIGAS
				? AsistenteBO.JORNADAS_TEMPORADA - 1 : 15;
		return edad.intValue() - (getJornadaMod() == ultimaJornadaTemporada ? 1 : 0);
	}
	/** Returns the effective age for a historical training round in the modern calendar. */
	public Integer getEdadEnJornada(int jornada) {
		return AsistenteBO.calcular_edad_jornada(this, jornada);
	}

	public void setEdad(Integer edad) {
		this.edad = edad;
		this.edadPersistida = edad;
	}

	/**
	 * Changes only the in-memory age used by training calculations. The persisted
	 * source age is retained so a read/modify/write cycle cannot rewrite history.
	 */
	public void setEdadCalculada(Integer edad) {
		this.edad = edad;
	}

	public Integer getEdadPersistida() {
		return edadPersistida == null ? edad : edadPersistida;
	}
	public DEMARCACION_ASISTENTE getDemarcacion() {
		return demarcacion;
	}

	public Integer getGrupoId() {
		return grupoId;
	}

	public void setGrupoId(Integer grupoId) {
		this.grupoId = grupoId;
	}

	public void setGrupoJugador(GrupoJugador grupoJugador) {
		this.grupoJugador = grupoJugador;
	}
	public void setDemarcacion(DEMARCACION_ASISTENTE demarcacion) {
		this.demarcacion = demarcacion;
	}

	// Solo permitimos pasar demarcaciones en este sentido
	public void setDemarcacion(DEMARCACION demarcacion) {
		this.demarcacion = DEMARCACION_ASISTENTE.valueOf(demarcacion.name());
	}

	public BigDecimal getPuntos() {
		return puntos;
	}
	public void setPuntos(BigDecimal puntos) {
		this.puntos = puntos;
	}
	public Integer getCondicion() {
		return condicion;
	}
	public void setCondicion(Integer condicion) {
		this.condicion = condicion;
	}
	public Integer getRapidez() {
		return rapidez;
	}
	public void setRapidez(Integer rapidez) {
		this.rapidez = rapidez;
	}
	public Integer getTecnica() {
		return tecnica;
	}
	public void setTecnica(Integer tecnica) {
		this.tecnica = tecnica;
	}
	public Integer getPases() {
		return pases;
	}
	public void setPases(Integer pases) {
		this.pases = pases;
	}
	public Integer getPorteria() {
		return porteria;
	}
	public void setPorteria(Integer porteria) {
		this.porteria = porteria;
	}
	public Integer getDefensa() {
		return defensa;
	}
	public void setDefensa(Integer defensa) {
		this.defensa = defensa;
	}
	public Integer getCreacion() {
		return creacion;
	}
	public void setCreacion(Integer creacion) {
		this.creacion = creacion;
	}
	public Integer getAnotacion() {
		return anotacion;
	}
	public void setAnotacion(Integer anotacion) {
		this.anotacion = anotacion;
	}

	public Integer getJornada() {
		return jornada;
	}

	public void setJornada(Integer jornada) {
		this.jornada = jornada;
	}

	/**
	 * Optional transfer boundary. It is intentionally nullable: legacy player
	 * documents do not contain enough information to reconstruct this value.
	 */
	public Integer getJornada_traspaso() {
		return jornada_traspaso;
	}

	public void setJornada_traspaso(Integer jornada_traspaso) {
		// This is the entry boundary for this tenure, not for earlier stays
		// represented by the linked snapshot chain.
		this.jornada_traspaso = jornada_traspaso;
	}

	public Integer getValor() {
		return valor;
	}

	public void setValor(Integer valor) {
		this.valor = valor;
	}

	public String getIcono() {
		return icono;
	}

	public void setIcono(String icono) {
		this.icono = icono;
	}

	public Integer getEdicion() {
		return edicion;
	}

	public void setEdicion(Integer edicion) {
		this.edicion = edicion;
	}

	public boolean isActualizado() {
		return actualizado;
	}

	public void setActualizado(boolean actualizado) {
		this.actualizado = actualizado;
	}

	public Integer getForma() {
		return forma;
	}

	public void setForma(Integer forma) {
		this.forma = forma;
	}

	public Integer getPais() {
		return pais;
	}

	public void setPais(Integer pais) {
		this.pais = pais;
	}

	public Date getFecha() {
		return fecha;
	}

	public void setFecha(Date fecha) {
		this.fecha = fecha;
	}

	public Integer getTarjetas() {
		return tarjetas;
	}

	public void setTarjetas(Integer tarjetas) {
		this.tarjetas = tarjetas;
	}

	public Integer getNt() {
		return nt;
	}

	public void setNt(Integer nt) {
		this.nt = nt;
	}

	public Integer getLesion() {
		return lesion;
	}

	public void setLesion(Integer lesion) {
		this.lesion = lesion;
	}

	public Integer getEn_venta() {
		return en_venta;
	}

	public void setEn_venta(Integer en_venta) {
		this.en_venta = en_venta;
	}

	public Float getMinutos() {
		return minutos;
	}

	public void setMinutos(Float minutos) {
		this.minutos = minutos;
	}

	public DEMARCACION getDemarcacion_entrenamiento() {
		return demarcacion_entrenamiento;
	}

	public void setDemarcacion_entrenamiento(DEMARCACION demarcacion_entrenamiento) {
		this.demarcacion_entrenamiento = demarcacion_entrenamiento;
	}

	public String getNotas() {
		return notas;
	}

	public void setNotas(String notas) {
		this.notas = notas;
	}

	public double getTalento_min() {
		return talento_min;
	}

	public void setTalento_min(Double talento_min) {
		this.talento_min = talento_min;
	}

	public double getTalento_max() {
		return talento_max;
	}

	public void setTalento_max(Double talento_max) {
		this.talento_max = talento_max;
	}

	public Integer getDisciplina_tactica() {
		return disciplina_tactica;
	}

	public void setDisciplina_tactica(Integer disciplina_tactica) {
		this.disciplina_tactica = disciplina_tactica;
	}

	public Integer getSalario() {
		return salario;
	}

	public void setSalario(Integer salario) {
		this.salario = salario;
	}

	public Integer getExperiencia() {
		return experiencia;
	}

	public void setExperiencia(Integer experiencia) {
		this.experiencia = experiencia;
	}

	public Integer getTrabajo_en_equipo() {
		return trabajo_en_equipo;
	}

	public void setTrabajo_en_equipo(Integer trabajo_en_equipo) {
		this.trabajo_en_equipo = trabajo_en_equipo;
	}

	public Integer getAltura() {
		return altura;
	}

	public void setAltura(Integer altura) {
		this.altura = altura;
	}

	public Integer getPeso() {
		return peso;
	}

	public void setPeso(Integer peso) {
		this.peso = peso;
	}

	public Integer getIMC() {
		return IMC;
	}

	public void setIMC(Integer iMC) {
		IMC = iMC;
	}

	public Double getTalento() {
		return talento;
	}

	public void setTalento(Double talento) {
		this.talento = talento;
	}

	public Usuario getUsuario() {
		return usuario;
	}

	public void setUsuario(Usuario usuario) {
		this.usuario = usuario;
	}

	public void setUsuario_recursivo(Usuario usuario) {
		this.usuario = usuario;
		if (original != null) {
			original.setUsuario_recursivo(usuario);
		}
	}

	public boolean isDestacar() {
		return destacar;
	}

	public void setDestacar(boolean destacar) {
		this.destacar = destacar;
	}

	public String getLogin_duenyo() {
		return login_duenyo;
	}

	public void setLogin_duenyo(String login_duenyo) {
		this.login_duenyo = login_duenyo;
	}

	public Juvenil getJuvenil() {
		return juvenil;
	}

	public void setJuvenil(Juvenil juvenil) {
		this.juvenil = juvenil;
	}

	public boolean isEntrenamiento_avanzado() {
		return entrenamiento_avanzado;
	}

	public void setEntrenamiento_avanzado(boolean entrenamiento_avanzado) {
		this.entrenamiento_avanzado = entrenamiento_avanzado;
	}

	public void setColor(String color) {
		this.color = color;
	}

	public String getColor() {
		return color;
	}

	public void setUsuario2(Usuario usuario2) {
		// The former club belongs to this tenure boundary only. Older snapshots
		// may represent a previous stay at the same club with different provenance.
		this.usuario2 = usuario2;
		this.usuario2_login = usuario2 == null ? null : usuario2.getLogin();
		if (original != null && pid != null && pid.intValue() <= 0) {
			original.setUsuario2(usuario2);
		}
	}

	public Usuario getUsuario2() {
		return usuario2;
	}

	public String getUsuario2Login() {
		return usuario2_login != null ? usuario2_login : (usuario2 == null ? null : usuario2.getLogin());
	}

	/** Stores the former-owner login independently from an optional local account object. */
	public void setUsuario2Login(String login) {
		this.usuario2_login = Util.nnvl(login);
	}

	public boolean isBot() {
		return bot;
	}

	public void setBot(boolean bot) {
		this.bot = bot;
	}
}

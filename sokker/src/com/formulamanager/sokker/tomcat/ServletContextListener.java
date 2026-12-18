package com.formulamanager.sokker.tomcat;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.MalformedURLException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

import javax.security.auth.login.LoginException;
import javax.servlet.ServletContextEvent;
import javax.servlet.annotation.WebListener;

import com.formulamanager.sokker.acciones.factorx.SERVLET_FACTORX.TIPO_FACTORX;
import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.SystemUtil;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.FactorxBO;
import com.formulamanager.sokker.bo.FactorxJugadorBO;
import com.formulamanager.sokker.bo.JugadorBO;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.LoginIpPenaltyDAO;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;

/**
 * Application Lifecycle Listener implementation class ServletContextListener
 *
 */
@WebListener
public class ServletContextListener implements javax.servlet.ServletContextListener {
    private static final String STARTUP_ERROR_ATTRIBUTE =
            ServletContextListener.class.getName() + ".startupError";
    private final Object lifecycleLock = new Object();
    private volatile Thread startupWorker;
    private volatile Thread scheduledWorker;
    private volatile boolean stopping;

    public ServletContextListener() {
    }

    public void contextDestroyed(ServletContextEvent event) {
        Thread startup;
        Thread scheduled;
        synchronized (lifecycleLock) {
            stopping = true;
            startup = startupWorker;
            scheduled = scheduledWorker;
        }
        stopWorker(startup);
        stopWorker(scheduled);
        // configure() is synchronized; shutdown waits for an in-flight migration
        // to leave that critical section before clearing the persistence state.
        SqlitePersistence.shutdown();
    }

    private void stopWorker(Thread worker) {
        if (worker == null) return;
        worker.interrupt();
        try {
            worker.join(5000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void contextInitialized(final ServletContextEvent event) {
        System.out.println("Iniciando ServletContextListener...");
        SystemUtil.saveRealPath(event.getServletContext());
        final File asistenteDirectory = new File(SystemUtil.getVar(SystemUtil.PATH));
        final File factorxDirectory = new File(FactorxJugadorBO.PATH_BASE, "factorx");

        startupWorker = new Thread("sokker-sqlite-startup") {
            @Override
            public void run() {
                long started = System.currentTimeMillis();
                try {
                    synchronized (lifecycleLock) {
                        // Serialize startup with contextDestroyed so a delayed worker
                        // cannot configure SQLite after the web application has stopped.
                        if (stopping) return;
                        SqlitePersistence.configure(asistenteDirectory, factorxDirectory);
                        System.out.println("Persistencia SQLite inicializada en "
                                + (System.currentTimeMillis() - started) + " ms: "
                                + SqlitePersistence.getAsistenteDatabaseFile() + " / "
                                + SqlitePersistence.getFactorxDatabaseFile());
                        if (!stopping) startScheduledWorker();
                    }
                } catch (Exception e) {
                    event.getServletContext().setAttribute(STARTUP_ERROR_ATTRIBUTE, Boolean.TRUE);
                    event.getServletContext().log("No se pudo inicializar la persistencia SQLite", e);
                    e.printStackTrace();
                }
            }
        };
        startupWorker.start();
    }

    private void startScheduledWorker() {
        scheduledWorker = new Thread("sokker-scheduled-worker") {
            @Override
            public synchronized void run() {
                boolean seguir = true;
                do {
                    Calendar c = Calendar.getInstance();
                    long milis = c.getTimeInMillis();
                    c.set(Calendar.HOUR_OF_DAY, 8);
                    c.set(Calendar.MINUTE, 0);
                    c.set(Calendar.SECOND, 0);
                    if (c.getTime().before(new Date())) c.add(Calendar.DAY_OF_MONTH, 1);
                    milis = c.getTimeInMillis() - milis;
                    try {
                        Thread.sleep(milis);
                        try {
                            tareas_miercoles();
                            borrar_backups_y_logs_antiguos();
                            actualizar_seleccionadores();
                            actualizar_factor_x();
                        } catch (RuntimeException e) {
                            e.printStackTrace();
                            try {
                                SERVLET_ASISTENTE._log_linea("_CONTEXT_LISTENER", "Error en tareas programadas: " + e);
                            } catch (IOException logError) {
                                logError.printStackTrace();
                            }
                        }
                    } catch (InterruptedException e) {
                        seguir = false;
                    }
                } while (seguir);
                System.out.println("Finalizando ServletContextListener...");
            }
        };
        scheduledWorker.start();
    }

//	private String[] obtener_archivos(String carpeta) {
//		File f = new File(AsistenteBO.PATH_BASE + carpeta);
//		Calendar c = Calendar.getInstance();
//		c.add(Calendar.DAY_OF_MONTH, -30);
//
//		String[] archivos = f.list(new FilenameFilter() {
//			@Override
//			public boolean accept(File dir, String name) {
//				File f = new File(AsistenteBO.PATH_BASE + carpeta + "/" + name);
//				return f.isFile() && c.getTime().after(new Date(f.lastModified()));
//			}
//		});
//		
//		return archivos;
//	}

	private void borrar_backups_y_logs_antiguos() {
System.out.print("Borrando backups...");
    	try {
    		new Navegador(true, null) {
    			@Override
    			protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
    				// Preserve the existing daily one-point decay using atomic SQL updates.
				LoginIpPenaltyDAO.decrementApplication();

				// Backup
					// Borramos los archivos anteriores al último mes
//    				for (String archivo : obtener_archivos("backup/")) {
//   					File f2 = new File(AsistenteBO.PATH_BACKUP + archivo);
//  					f2.delete();
//    				}
    				
    				// Logs
    				// Borramos las líneas anteriores al último mes
    				SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yy"); 
    				Calendar c = Calendar.getInstance();
    				c.add(Calendar.DAY_OF_MONTH, -30);

    				for (String archivo : new File(SystemUtil.getLogsPath()).list()) {
    					String salida = "";
    					try (FileInputStream bis = new FileInputStream(SystemUtil.getLogsPath() + archivo)) {
    						BufferedReader br = new BufferedReader(new InputStreamReader(bis));
    				        String linea;
						while ((linea = br.readLine()) != null) {
							if (linea.length() > 0) {
								try {
										if (linea.split(" ")[0].length() > 0) {
	    									Date d = sdf.parse(linea.split(" ")[0]);
											// Si la línea es del último mes, la mantenemos
											if (c.getTime().before(d)) {
												salida += linea + "\r\n";
											}
										}
									} catch (ParseException e) {
//										e.printStackTrace();
									} catch (Exception e) {
										System.out.println(archivo + " - " + e + ": " + linea);										
									}
    							}
    						}
    					}

    					try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(SystemUtil.getLogsPath() + archivo, false))) {
    						// Guardamos las líneas filtradas
    						bos.write(salida.getBytes());
    					}
    				}
					
    			}
    		};
		} catch (FailingHttpStatusCodeException | IOException | LoginException | ParseException e) {
			e.printStackTrace();
			try {
				SERVLET_ASISTENTE._log_linea("_CONTEXT_LISTENER", "Error borrando backups: " + e);
			} catch (IOException e1) {
				e1.printStackTrace();
				throw new RuntimeException(e1);
			}
		}
System.out.println("OK");
	}
	
    private void actualizar_factor_x() {
System.out.print("Actualizando Factor X...");
    	try {
    		int[] jornada_actual = new int[1];

    		new Navegador(true, null) {
    			@Override
    			protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
					jornada_actual[0] = obtener_jornada(navegador);
    			}
    		};
    		
    		new Navegador(false, null) {
    			@Override
    			protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
				for (TIPO_FACTORX tipo : TIPO_FACTORX.values()) {
					FactorxBO.actualizar_todos(tipo, navegador, jornada_actual[0]);
				}
    			}
    		};
		} catch (FailingHttpStatusCodeException | IOException | LoginException | ParseException e) {
			e.printStackTrace();
			try {
				SERVLET_ASISTENTE._log_linea("_CONTEXT_LISTENER", "Error actualizando Factor X: " + e);
			} catch (IOException e1) {
				e1.printStackTrace();
				throw new RuntimeException(e1);
			}
		}
System.out.println("OK");
    }

    public void actualizar_seleccionadores() {
System.out.print("Actualizando seleccionadores...");
    	try {
			new Navegador(true, null) {
				@Override
				protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
	    			AsistenteBO.actualizar_seleccionadores(navegador);
				}
			};
		} catch (FailingHttpStatusCodeException | IOException | LoginException | ParseException e) {
			e.printStackTrace();
			try {
				SERVLET_ASISTENTE._log_linea("_CONTEXT_LISTENER", "Error actualizando seleccionadores: " + e);
			} catch (IOException e1) {
				e1.printStackTrace();
				throw new RuntimeException(e1);
			}
		}
System.out.println("OK");
    }
    
//    public void buscar_jugadores() {
//    	try {
//    		int[] jornada_actual = new int[1];
//
//    		new Navegador(true, null) {
//    			@Override
//    			protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
//					jornada_actual[0] = obtener_jornada(navegador);
//    			}
//    		};
//
//    		new Navegador(null) {
//				@Override
//				protected void execute(WebClient navegador) throws FailingHttpStatusCodeException, MalformedURLException, IOException, LoginException {
//					Set<Integer> selecciones = AsistenteBO.buscar_selecciones();
//				
//					for (int tid : selecciones) {
//						List<Jugador> jugadores_transferencias = AsistenteBO.buscar_transferencias(navegador, tid, jornada_actual[0]);
//						System.out.println("Leidos " + jugadores_transferencias.size() + " jugadores de " + tid);
//
//						// Leemos todos los jugadores del país
//						List<Jugador> jugadores = AsistenteBO.leer_jugadores(tid, null, false, null/*usuario*/);
//						List<Jugador> jugadores_u21 = AsistenteBO.leer_jugadores(tid + 400, null, false, null/*usuario*/);
//						List<Jugador> jugadores_historico = AsistenteBO.leer_jugadores(tid, null, true, null/*usuario*/);
//						List<Jugador> jugadores_historico_u21 = AsistenteBO.leer_jugadores(tid + 400, null, true, null/*usuario*/);
//
//						for (Jugador j : jugadores_transferencias) {
//							j.setFecha(new Date());
//							j.setTid(tid + j.getEdad() > 21 ? 0 : 400);
//							j.setPais(tid);
//							j.setActualizado(true);
//							j.setJornada(jornada_actual[0]);
//							j.setEn_venta(1);
//
//							List<Jugador> destino;
//
//							// Si el jugador pertenece al equipo, lo actualizamos ah�
//							// Si no, lo actualizamos/insertamos en el hist�rico correspondiente seg�n la edad
//							if (jugadores.contains(j)) {
//								destino = jugadores;
//							} else if (jugadores_u21.contains(j)) {
//								destino = jugadores_u21;
//							} else if (jugadores_historico_u21.contains(j) && j.getEdad() > 21) {
//								// Ha pasado de 21 a�os a 22, lo cambiamos de hist�rico
//								Jugador j2 = jugadores_historico_u21.get(jugadores_historico_u21.indexOf(j));
//								jugadores_historico_u21.remove(j2);
//								jugadores_historico.add(j2);
//								destino = jugadores_historico;
//							} else if (j.getEdad() > 21) {
//								destino = jugadores_historico;
//							} else {
//								destino = jugadores_historico_u21;
//							}
//							
//							if (destino.contains(j)) {
//								Jugador antiguo = destino.get(destino.indexOf(j));
//								j = AsistenteBO.combinar_jugadores(j, antiguo);
//								destino.remove(antiguo);
//							}
//							destino.add(j);
//						}
//
//						// Grabamos todo
//						AsistenteBO.grabar_jugadores(jugadores, tid, jornada_actual[0], false);
//						AsistenteBO.grabar_jugadores(jugadores_u21, tid + 400, jornada_actual[0], false);
//						AsistenteBO.grabar_jugadores(jugadores_historico, tid, jornada_actual[0], true);
//						AsistenteBO.grabar_jugadores(jugadores_historico_u21, tid + 400, jornada_actual[0], true);
//					}
//				}
//			};
//
//		} catch (FailingHttpStatusCodeException | IOException | LoginException e) {
//			e.printStackTrace();
//			throw new RuntimeException(e);
//		}
//    }

	private void tareas_miercoles() {
		Calendar c = Calendar.getInstance();
		if (c.get(Calendar.DAY_OF_WEEK) == Calendar.WEDNESDAY) {
			AsistenteBO.crear_backups();
			AsistenteBO.enviar_backups();
		}
	}
}

package com.formulamanager.sokker.entity;

/** A player display group. Built-in defaults have no team; custom groups belong to one team. */
public final class GrupoJugador {
    private final int id;
    private final Integer tid;
    private final String code;
    private final String name;
    private final int sortOrder;
    private final int sumskillRapidez;
    private final int sumskillTecnica;
    private final int sumskillPases;
    private final int sumskillPorteria;
    private final int sumskillDefensa;
    private final int sumskillCreacion;
    private final int sumskillAnotacion;

    public GrupoJugador(int id, Integer tid, String code, String name, int sortOrder) {
        this(id, tid, code, name, sortOrder, 100, 100, 100, 100, 100, 100, 100);
    }

    public GrupoJugador(int id, Integer tid, String code, String name, int sortOrder,
            int sumskillRapidez, int sumskillTecnica, int sumskillPases, int sumskillPorteria,
            int sumskillDefensa, int sumskillCreacion, int sumskillAnotacion) {
        this.id = id;
        this.tid = tid;
        this.code = code;
        this.name = name;
        this.sortOrder = sortOrder;
        this.sumskillRapidez = sumskillRapidez;
        this.sumskillTecnica = sumskillTecnica;
        this.sumskillPases = sumskillPases;
        this.sumskillPorteria = sumskillPorteria;
        this.sumskillDefensa = sumskillDefensa;
        this.sumskillCreacion = sumskillCreacion;
        this.sumskillAnotacion = sumskillAnotacion;
    }

    public int getId() { return id; }
    public Integer getTid() { return tid; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public int getSortOrder() { return sortOrder; }
    public int getSumskillRapidez() { return sumskillRapidez; }
    public int getSumskillTecnica() { return sumskillTecnica; }
    public int getSumskillPases() { return sumskillPases; }
    public int getSumskillPorteria() { return sumskillPorteria; }
    public int getSumskillDefensa() { return sumskillDefensa; }
    public int getSumskillCreacion() { return sumskillCreacion; }
    public int getSumskillAnotacion() { return sumskillAnotacion; }
    public boolean isDefault() { return tid == null; }
}

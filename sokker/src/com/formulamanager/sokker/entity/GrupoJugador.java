package com.formulamanager.sokker.entity;

/** A player display group. Built-in defaults have no team; custom groups belong to one team. */
public final class GrupoJugador {
    private final int id;
    private final Integer tid;
    private final String code;
    private final String name;
    private final int sortOrder;

    public GrupoJugador(int id, Integer tid, String code, String name, int sortOrder) {
        this.id = id;
        this.tid = tid;
        this.code = code;
        this.name = name;
        this.sortOrder = sortOrder;
    }

    public int getId() { return id; }
    public Integer getTid() { return tid; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public int getSortOrder() { return sortOrder; }
    public boolean isDefault() { return tid == null; }
}

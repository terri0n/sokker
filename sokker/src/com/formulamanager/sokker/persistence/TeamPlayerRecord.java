package com.formulamanager.sokker.persistence;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;

import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Jugador.DEMARCACION;
import com.formulamanager.sokker.entity.Jugador.DEMARCACION_ASISTENTE;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.Usuario;

/**
 * Typed in-memory representation of one team-owned player/junior record.
 * Former-club snapshots linked through setOriginalCompartido are deliberately
 * excluded: those are read-only data owned by the seller and loaded on demand.
 */
public final class TeamPlayerRecord {
    public static final class Snapshot {
        public Integer round;
        public Integer age;
        public Integer value;
        public Integer condition;
        public Integer speed;
        public Integer technique;
        public Integer passing;
        public Integer goalkeeping;
        public Integer defending;
        public Integer playmaking;
        public Integer scoring;
        public Integer injury;
        public Integer form;
        public String trainingPosition;
        public Float trainingMinutes;
        public Integer experience;
        public Integer tacticalDiscipline;
        public Integer teamwork;
        public boolean advancedTraining;
        public Integer juniorLevel;
        public Integer juniorWeeks;
        public final List<String> extensions = new ArrayList<String>();

        @Override
        public boolean equals(Object value) {
            if (this == value) return true;
            if (!(value instanceof Snapshot)) return false;
            Snapshot other = (Snapshot) value;
            return Objects.equals(round, other.round) && Objects.equals(age, other.age)
                    && Objects.equals(this.value, other.value) && Objects.equals(condition, other.condition)
                    && Objects.equals(speed, other.speed) && Objects.equals(technique, other.technique)
                    && Objects.equals(passing, other.passing) && Objects.equals(goalkeeping, other.goalkeeping)
                    && Objects.equals(defending, other.defending) && Objects.equals(playmaking, other.playmaking)
                    && Objects.equals(scoring, other.scoring) && Objects.equals(injury, other.injury)
                    && Objects.equals(form, other.form) && Objects.equals(trainingPosition, other.trainingPosition)
                    && Objects.equals(trainingMinutes, other.trainingMinutes)
                    && Objects.equals(experience, other.experience)
                    && Objects.equals(tacticalDiscipline, other.tacticalDiscipline)
                    && Objects.equals(teamwork, other.teamwork)
                    && advancedTraining == other.advancedTraining
                    && Objects.equals(juniorLevel, other.juniorLevel)
                    && Objects.equals(juniorWeeks, other.juniorWeeks)
                    && extensions.equals(other.extensions);
        }

        @Override
        public int hashCode() {
            return Objects.hash(round, age, value, condition, speed, technique, passing, goalkeeping,
                    defending, playmaking, scoring, injury, form, trainingPosition, trainingMinutes,
                    experience, tacticalDiscipline, teamwork, Boolean.valueOf(advancedTraining),
                    juniorLevel, juniorWeeks, extensions);
        }
    }

    public final int pid;
    /** Actual Sokker club TID carried by the player payload (zero is valid for NTDB records). */
    public final int tid;
    /** Dataset key: a club TID for club rosters, or a country/selection ID for NTDB. */
    public final int datasetTid;
    public final boolean junior;
    public final String name;
    public final String assistantDemarcation;
    public final Integer assistantGroupId;
    public final Integer countryId;
    public final Date updatedAt;
    public final boolean updated;
    public final Integer cards;
    public final Integer nationalTeam;
    public final Integer injury;
    public final Integer saleStatus;
    public final String notes;
    public final Integer salary;
    public final Integer height;
    public final Integer weight;
    public final Integer bmi;
    public final Double talent;
    public final boolean highlight;
    public final String color;
    public final String formerOwnerLogin;
    public final boolean bot;
    public final Integer edition;
    public final boolean fieldPlayer;
    public final List<Snapshot> snapshots;

    /** Lightweight former-junior link populated only by the main player-list JOIN. */
    public Integer linkedJuniorPid;
    public Integer linkedJuniorFirstRound;
    public Integer linkedJuniorLastRound;
    public Float linkedJuniorTalentSlope;

    TeamPlayerRecord(int pid, int tid, int datasetTid, boolean junior, String name,
            String assistantDemarcation, Integer assistantGroupId, Integer countryId, Date updatedAt, boolean updated,
            Integer cards, Integer nationalTeam, Integer injury, Integer saleStatus, String notes,
            Integer salary, Integer height, Integer weight, Integer bmi, Double talent,
            boolean highlight, String color, String formerOwnerLogin, boolean bot, Integer edition,
            boolean fieldPlayer, List<Snapshot> snapshots) {
        this.pid = pid;
        this.tid = tid;
        this.datasetTid = datasetTid;
        this.junior = junior;
        this.name = name;
        this.assistantDemarcation = assistantDemarcation;
        this.assistantGroupId = assistantGroupId;
        this.countryId = countryId;
        this.updatedAt = copyDate(updatedAt);
        this.updated = updated;
        this.cards = cards;
        this.nationalTeam = nationalTeam;
        this.injury = injury;
        this.saleStatus = saleStatus;
        this.notes = notes;
        this.salary = salary;
        this.height = height;
        this.weight = weight;
        this.bmi = bmi;
        this.talent = talent;
        this.highlight = highlight;
        this.color = color;
        this.formerOwnerLogin = formerOwnerLogin;
        this.bot = bot;
        this.edition = edition;
        this.fieldPlayer = fieldPlayer;
        this.snapshots = Collections.unmodifiableList(new ArrayList<Snapshot>(snapshots));
    }

    /**
     * Restores snapshots from already closed rounds using the persisted
     * pre-update records. Incoming in-memory normalization may add missing
     * weeks, but it must never rewrite a round that was closed before this
     * update began.
     */
    static TeamPlayerRecord preserveClosedSnapshots(TeamPlayerRecord updated,
            TeamPlayerRecord expectedCurrent, TeamPlayerRecord expectedHistorical,
            int lastUpdatedRound) {
        if (updated == null) return null;
        java.util.Map<Integer, Snapshot> snapshotsByRound =
                new java.util.TreeMap<Integer, Snapshot>(java.util.Collections.reverseOrder());
        if (updated.snapshots != null) {
            for (Snapshot snapshot : updated.snapshots) {
                if (snapshot == null || snapshot.round == null)
                    throw new IllegalArgumentException("Player snapshot without round for PID " + updated.pid);
                snapshotsByRound.put(snapshot.round, snapshot);
            }
        }
        TeamPlayerRecord[] previous = { expectedCurrent, expectedHistorical };
        for (TeamPlayerRecord record : previous) {
            if (record == null) continue;
            for (Snapshot snapshot : record.snapshots) {
                if (snapshot == null || snapshot.round == null)
                    throw new IllegalArgumentException("Persisted snapshot without round for PID " + updated.pid);
                if (snapshot.round.intValue() < lastUpdatedRound) {
                    // The persisted copy wins over any normalized in-memory copy.
                    snapshotsByRound.put(snapshot.round, snapshot);
                }
            }
        }
        List<Snapshot> merged = new ArrayList<Snapshot>(snapshotsByRound.values());
        return new TeamPlayerRecord(updated.pid, updated.tid, updated.datasetTid, updated.junior,
                updated.name, updated.assistantDemarcation, updated.assistantGroupId, updated.countryId, updated.updatedAt,
                updated.updated, updated.cards, updated.nationalTeam, updated.injury, updated.saleStatus,
                updated.notes, updated.salary, updated.height, updated.weight, updated.bmi, updated.talent,
                updated.highlight, updated.color, updated.formerOwnerLogin, updated.bot, updated.edition,
                updated.fieldPlayer, merged);
    }

    public static TeamPlayerRecord fromEntity(Jugador player) {
        if (player == null || player.getTid() == null) {
            throw new IllegalArgumentException("A persisted player requires a TID");
        }
        return fromEntity(player, player.getTid().intValue(), false);
    }

    /**
     * A player belongs to a dataset, not to an Asistente account. Usuario is
     * optional runtime context used by some calculations and UI operations;
     * it is never a persistence prerequisite.
     */
    public static TeamPlayerRecord fromEntity(Jugador player, int datasetTid,
            boolean allowUnknownClubTid) {
        if (player == null) {
            throw new IllegalArgumentException("A persisted player is required");
        }
        if (player.getPid() == null || player.getTid() == null
                || player.getPid().intValue() < 0 || player.getTid().intValue() < 0
                || (!allowUnknownClubTid && player.getTid().intValue() == 0)
                || datasetTid <= 0) {
            throw new IllegalArgumentException("A persisted player requires a valid PID, dataset ID and club TID");
        }
        boolean junior = player instanceof Juvenil;
        List<Snapshot> snapshots = new ArrayList<Snapshot>();
        Jugador cursor = player;
        while (cursor != null) {
            snapshots.add(fromEntitySnapshot(cursor));
            // The link from this object to its original is an external,
            // read-only seller history. It must never be copied into this TID.
            if (cursor.isOriginalCompartido()) break;
            cursor = cursor.getOriginal();
        }
        return new TeamPlayerRecord(player.getPid().intValue(), player.getTid().intValue(), datasetTid, junior,
                player.getNombre(), player.getDemarcacion() == null ? null : player.getDemarcacion().name(),
                player.getGrupoId(), player.getPais(), player.getFecha(), player.isActualizado(), player.getTarjetas(),
                player.getNt(), player.getLesion(), player.getEn_venta(), player.getNotas(),
                player.getSalario(), player.getAltura(), player.getPeso(), player.getIMC(),
                player.getTalento(), player.isDestacar(), player.getColor(), player.getUsuario2Login(),
                player.isBot(), player.getEdicion(), junior && ((Juvenil) player).isJugador_campo(), snapshots);
    }

    public Jugador toSummaryEntity(Usuario owner, Usuario formerOwner) {
        if (snapshots.isEmpty()) throw new IllegalStateException("Player record has no snapshots");
        int count = Math.min(26, snapshots.size());
        TeamPlayerRecord summary = new TeamPlayerRecord(pid, tid, datasetTid, junior, name, assistantDemarcation,
                assistantGroupId, countryId, updatedAt, updated, cards, nationalTeam, injury, saleStatus, notes,
                salary, height, weight, bmi, talent, highlight, color, formerOwnerLogin, bot,
                edition, fieldPlayer, snapshots.subList(0, count));
        return summary.toEntity(owner, formerOwner);
    }

    public Jugador toEntity(Usuario owner, Usuario formerOwner) {
        if (snapshots.isEmpty()) throw new IllegalStateException("Player record has no snapshots");
        Jugador root = newSnapshotEntity(snapshots.get(0), owner, formerOwner);
        root.setNombre(name);
        root.setTid(Integer.valueOf(tid));
        root.setDemarcacion(assistantDemarcation == null ? null
                : DEMARCACION_ASISTENTE.valueOf(assistantDemarcation));
        root.setGrupoId(assistantGroupId);
        root.setPais(countryId);
        root.setFecha(copyDate(updatedAt));
        root.setActualizado(updated);
        root.setTarjetas(cards);
        root.setNt(nationalTeam);
        root.setEn_venta(saleStatus);
        root.setNotas(notes);
        root.setSalario(salary);
        root.setAltura(height);
        root.setPeso(weight);
        root.setIMC(bmi);
        root.setTalento(talent);
        root.setDestacar(highlight);
        root.setColor(color);
        root.setBot(bot);
        root.setEdicion(edition);
        if (junior) ((Juvenil) root).setJugador_campo(fieldPlayer);

        Jugador parent = root;
        for (int i = 1; i < snapshots.size(); i++) {
            Jugador previous = newSnapshotEntity(snapshots.get(i), owner, formerOwner);
            if (!junior) {
                // Stored ages are source data. Rebuild the effective training age in
                // memory from the latest snapshot, without rewriting the persisted age.
                Integer previousRound = previous.getJornada();
                Integer trainingAge = previousRound == null ? null
                        : root.getEdadEnJornada(previousRound.intValue());
                if (trainingAge != null) previous.setEdadCalculada(trainingAge);
            }
            parent.setOriginal(previous);
            parent = previous;
        }
        return root;
    }

    /** Builds a lightweight current-club training snapshot for near-POP calculations. */
    public Jugador toTrainingSnapshotEntity(Snapshot snapshot, Usuario owner) {
        if (snapshot == null) throw new IllegalArgumentException("A training snapshot is required");
        if (junior) throw new IllegalStateException("Junior records do not have player near-POP training");
        return newSnapshotEntity(snapshot, owner, null);
    }

    private Jugador newSnapshotEntity(Snapshot snapshot, Usuario owner, Usuario formerOwner) {
        Jugador entity = junior ? new Juvenil(pid) : new Jugador();
        entity.setPid(Integer.valueOf(pid));
        entity.setTid(Integer.valueOf(tid));
        entity.setNombre(name);
        entity.setDemarcacion(assistantDemarcation == null ? null
                : DEMARCACION_ASISTENTE.valueOf(assistantDemarcation));
        entity.setGrupoId(assistantGroupId);
        entity.setUsuario(owner);
        entity.setUsuario2(formerOwner);
        entity.setUsuario2Login(formerOwnerLogin);
        entity.setJornada(snapshot.round);
        entity.setEdad(snapshot.age);
        entity.setValor(snapshot.value);
        entity.setCondicion(snapshot.condition);
        entity.setRapidez(snapshot.speed);
        entity.setTecnica(snapshot.technique);
        entity.setPases(snapshot.passing);
        entity.setPorteria(snapshot.goalkeeping);
        entity.setDefensa(snapshot.defending);
        entity.setCreacion(snapshot.playmaking);
        entity.setAnotacion(snapshot.scoring);
        entity.setLesion(snapshot.injury);
        entity.setForma(snapshot.form);
        entity.setDemarcacion_entrenamiento(snapshot.trainingPosition == null ? null
                : DEMARCACION.valueOf(snapshot.trainingPosition));
        entity.setMinutos(snapshot.trainingMinutes);
        entity.setExperiencia(snapshot.experience);
        entity.setDisciplina_tactica(snapshot.tacticalDiscipline);
        entity.setTrabajo_en_equipo(snapshot.teamwork);
        entity.setEntrenamiento_avanzado(snapshot.advancedTraining);
        entity.setCamposExtraSerializacion(snapshot.extensions);
        if (junior) {
            Juvenil youth = (Juvenil) entity;
            youth.setNivel(snapshot.juniorLevel == null ? 0 : snapshot.juniorLevel.intValue());
            youth.setSemanas(snapshot.juniorWeeks == null ? 0 : snapshot.juniorWeeks.intValue());
            youth.setJugador_campo(fieldPlayer);
        }
        return entity;
    }

    @Override
    public boolean equals(Object value) {
        if (this == value) return true;
        if (!(value instanceof TeamPlayerRecord)) return false;
        TeamPlayerRecord other = (TeamPlayerRecord) value;
        return pid == other.pid && tid == other.tid && datasetTid == other.datasetTid && junior == other.junior
                && Objects.equals(name, other.name)
                && Objects.equals(assistantDemarcation, other.assistantDemarcation)
                && Objects.equals(assistantGroupId, other.assistantGroupId)
                && Objects.equals(countryId, other.countryId)
                && Objects.equals(updatedAt, other.updatedAt)
                && updated == other.updated
                && Objects.equals(cards, other.cards)
                && Objects.equals(nationalTeam, other.nationalTeam)
                && Objects.equals(injury, other.injury)
                && Objects.equals(saleStatus, other.saleStatus)
                && Objects.equals(notes, other.notes)
                && Objects.equals(salary, other.salary)
                && Objects.equals(height, other.height)
                && Objects.equals(weight, other.weight)
                && Objects.equals(bmi, other.bmi)
                && Objects.equals(talent, other.talent)
                && highlight == other.highlight
                && Objects.equals(color, other.color)
                && Objects.equals(formerOwnerLogin, other.formerOwnerLogin)
                && bot == other.bot
                && Objects.equals(edition, other.edition)
                && fieldPlayer == other.fieldPlayer
                && snapshots.equals(other.snapshots);
    }

    @Override
    public int hashCode() {
        return Objects.hash(Integer.valueOf(pid), Integer.valueOf(tid), Integer.valueOf(datasetTid), Boolean.valueOf(junior),
                name, assistantDemarcation, assistantGroupId, countryId, updatedAt, Boolean.valueOf(updated), cards,
                nationalTeam, injury, saleStatus, notes, salary, height, weight, bmi, talent,
                Boolean.valueOf(highlight), color, formerOwnerLogin, Boolean.valueOf(bot), edition,
                Boolean.valueOf(fieldPlayer), snapshots);
    }

    private static Date copyDate(Date value) {
        return value == null ? null : new Date(value.getTime());
    }

    private static Snapshot fromEntitySnapshot(Jugador entity) {
        Snapshot data = new Snapshot();
        data.round = entity.getJornada();
        data.age = entity.getEdadPersistida();
        data.value = entity.getValor();
        data.condition = entity.getCondicion();
        data.speed = entity.getRapidez();
        data.technique = entity.getTecnica();
        data.passing = entity.getPases();
        data.goalkeeping = entity.getPorteria();
        data.defending = entity.getDefensa();
        data.playmaking = entity.getCreacion();
        data.scoring = entity.getAnotacion();
        data.injury = entity.getLesion();
        data.form = entity.getForma();
        data.trainingPosition = entity.getDemarcacion_entrenamiento() == null ? null
                : entity.getDemarcacion_entrenamiento().name();
        data.trainingMinutes = entity.getMinutos();
        data.experience = entity.getExperiencia();
        data.tacticalDiscipline = entity.getDisciplina_tactica();
        data.teamwork = entity.getTrabajo_en_equipo();
        data.advancedTraining = entity.isEntrenamiento_avanzado();
        if (entity instanceof Juvenil) {
            Juvenil youth = (Juvenil) entity;
            data.juniorLevel = Integer.valueOf(youth.getNivel());
            data.juniorWeeks = Integer.valueOf(youth.getSemanas());
        }
        data.extensions.addAll(entity.getCamposExtraSerializacion());
        return data;
    }

}

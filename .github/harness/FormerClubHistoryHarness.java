package com.formulamanager.sokker.dao;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;

/** Verifies the read-only join between destination and former-club histories. */
public final class FormerClubHistoryHarness {
    public static void main(String[] args) throws Exception {
        Usuario destinationUser = new Usuario(Integer.valueOf(5588), "Destination");
        Usuario sellerUser = new Usuario(Integer.valueOf(5661), "Seller");
        Usuario olderSeller = new Usuario(Integer.valueOf(5000), "OlderSeller");
        destinationUser.setCompartir_entrenamiento_traspasados(true);
        sellerUser.setCompartir_entrenamiento_traspasados(true);

        Jugador transferGuard = player(destinationUser, 160);
        transferGuard.setJornada_traspaso(Integer.valueOf(150));
        require(!AsistenteDAO.pertenece_a_etapa_actual(transferGuard, 149),
                "Destination training reports must not contribute weeks before the transfer boundary");
        require(AsistenteDAO.pertenece_a_etapa_actual(transferGuard, 150)
                        && AsistenteDAO.pertenece_a_etapa_actual(transferGuard, 151),
                "The transfer week and later weeks must remain available to the destination report");
        Jugador legacyPlayer = player(destinationUser, 160);
        require(AsistenteDAO.pertenece_a_etapa_actual(legacyPlayer, 149),
                "Players without transfer provenance must retain their existing training report behavior");

        Jugador destination = player(destinationUser, 1222);
        Jugador destinationWeek = player(destinationUser, 1221);
        Jugador contaminatedDestinationWeek = player(destinationUser, 1220);
        destination.setOriginal(destinationWeek);
        destinationWeek.setOriginal(contaminatedDestinationWeek);

        Jugador sellerRoot = player(sellerUser, 1222); // stale seller snapshot after the sale
        Jugador sellerWeek = player(sellerUser, 1220);
        Jugador sellerOlderWeek = player(sellerUser, 1219);
        sellerRoot.setOriginal(sellerWeek);
        sellerWeek.setOriginal(sellerOlderWeek);

        AsistenteBO.enlazar_historial_traspaso(destination, sellerRoot, 1221, null);
        require(destination.getOriginal() == destinationWeek,
                "Destination training week must remain the first snapshot after the transfer");
        require(destinationWeek.getOriginal() == sellerWeek,
                "The latest seller-owned week must be linked after the destination boundary");
        require(sellerWeek.getUsuario_jornada() == sellerUser,
                "Shared seller snapshots must retain the seller's training configuration");
        require(!destination.serializar(true).contains(",1220,"),
                "Read-only shared history must never be serialized into the destination record");

        Jugador secondDestination = player(destinationUser, 1222);
        Jugador secondDestinationWeek = player(destinationUser, 1221);
        secondDestination.setOriginal(secondDestinationWeek);
        Jugador sellerWithPreviousOwner = player(sellerUser, 1222);
        Jugador sellerOwnedWeek = player(sellerUser, 1220);
        Jugador sellerEntryWeek = player(sellerUser, 1210);
        Jugador previousClubWeek = player(olderSeller, 1209);
        sellerWithPreviousOwner.setOriginal(sellerOwnedWeek);
        sellerOwnedWeek.setOriginal(sellerEntryWeek);
        sellerEntryWeek.setOriginal(previousClubWeek);
        sellerWithPreviousOwner.setUsuario2(olderSeller);
        sellerWithPreviousOwner.setJornada_traspaso(Integer.valueOf(1210));

        AsistenteBO.enlazar_historial_traspaso(secondDestination, sellerWithPreviousOwner, 1221,
                Integer.valueOf(1210));
        require(secondDestination.getOriginal().getOriginal() == sellerOwnedWeek,
                "Only weeks owned by the immediate seller may be joined");
        require(sellerEntryWeek.getOriginal() == null,
                "Weeks before the seller acquired the player must not be attributed to the seller");
        require(sellerOwnedWeek.getUsuario_jornada() == sellerUser,
                "Seller-owned weeks must use the seller account even when it has an older owner");
        require(sellerWithPreviousOwner.getUsuario2() == olderSeller
                && Integer.valueOf(1210).equals(sellerWithPreviousOwner.getJornada_traspaso())
                && sellerOwnedWeek.getUsuario2() == null
                && sellerOwnedWeek.getJornada_traspaso() == null,
                "Transfer metadata must stay on the tenure root and not leak into its training snapshots");

        // A Thursday-after-training transfer can have a current snapshot in
        // week 1221 while the first destination training round is 1222.
        Jugador thursdayDestination = player(destinationUser, 1221);
        thursdayDestination.setUsuario2(sellerUser);
        thursdayDestination.setJornada_traspaso(Integer.valueOf(1222));
        Jugador thursdaySellerWeek = player(sellerUser, 1221);
        AsistenteBO.enlazar_historial_traspaso(thursdayDestination, thursdaySellerWeek, 1222, null);
        require(thursdayDestination.getOriginal() == null,
                "The destination root already represents the seller's completed training week");
        require(thursdayDestination.getUsuario_jornada() == sellerUser,
                "A post-training transfer root must be interpreted with the seller's training settings");

        Jugador noSharedHistory = player(destinationUser, 1222);
        noSharedHistory.setOriginal(player(destinationUser, 1221));
        AsistenteBO.enlazar_historial_traspaso(noSharedHistory, null, 1222, null);
        require(noSharedHistory.getOriginal() != null
                        && Integer.valueOf(1221).equals(noSharedHistory.getOriginal().getJornada())
                        && noSharedHistory.getOriginal().getUsuario_jornada() == destinationUser,
                "Without a seller-owned training week, an earlier destination tenure must remain visible");

        Jugador noBoundaryDestination = player(destinationUser, 1222);
        Jugador destinationPreTransfer = player(destinationUser, 1221);
        noBoundaryDestination.setOriginal(destinationPreTransfer);
        Jugador ambiguousSeller = player(sellerUser, 1222);
        Jugador ambiguousSellerOlderWeek = player(sellerUser, 1220);
        ambiguousSeller.setOriginal(ambiguousSellerOlderWeek);
        ambiguousSeller.setUsuario2(olderSeller);
        boolean missingBoundaryRejected = false;
        try {
            AsistenteBO.enlazar_historial_traspaso(noBoundaryDestination, ambiguousSeller, 1221, null);
        } catch (java.io.IOException expected) {
            missingBoundaryRejected = expected.getMessage().contains("Falta la jornada de entrada");
        }
        require(missingBoundaryRejected,
                "An unknown seller-entry boundary must be reported as an explicit data error");
        require(noBoundaryDestination.getOriginal() == destinationPreTransfer
                && ambiguousSeller.getOriginal() == ambiguousSellerOlderWeek,
                "A failed history link must not partially prune either source chain");
    }

    private static Jugador player(Usuario owner, int round) {
        Jugador player = new Jugador(Integer.valueOf(40426869), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), owner.getTid(), owner);
        player.setJornada(Integer.valueOf(round));
        return player;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

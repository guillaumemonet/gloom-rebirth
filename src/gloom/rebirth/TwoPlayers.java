package gloom.rebirth;

import fr.eloane.kit.net.LanGame;
import fr.eloane.kit.net.LinkException;
import fr.eloane.kit.net.PendingLink;
import fr.eloane.kit.net.SerialLink;
import gloom.engine.Obj;
import gloom.engine.Rng;
import gloom.engine.World;
import gloom.host.Font;
import gloom.host.Game;
import gloom.host.LevelScene;
import gloom.host.Menu;
import gloom.host.Progress;
import gloom.host.Screen;
import gloom.net.NetPlay;

import java.util.Locale;
import java.util.function.Supplier;

/**
 * Le jeu à deux de Gloom (ensemble ou en combat) sur le réseau local, pour Rebirth : le même
 * déroulement que gloom-java ({@code gloom.kit.Session}), mais pas à pas, sans boucle bloquante,
 * puisque Rebirth reçoit une image à la fois du kit.
 *
 * <p>Chaque appel à {@link #frame} fait avancer les menus de liaison ou la partie d'un pas. Le
 * résultat dit à Rebirth quoi montrer : un écran 2D (déjà dessiné dans {@link Screen#fb}), la scène
 * 3D après un pas joué, la scène 3D figée (la manette de l'autre machine n'est pas encore là), ou la
 * fin (retour au menu principal).
 */
final class TwoPlayers {

    enum Out { SCREEN, STEPPED, WAITING, DONE }

    private enum State { ROLE, CONNECT, LINKED_MENU, CHECKPOINT, COMBAT_MENU, CLIENT_WAIT, GAME, NOTICE, DONE }

    // Essais sans joueur (deux instances sur une machine), comme gloom-java : -Dgloom.net=host|join,
    // -Dgloom.net.mode=coop|combat, -Dgloom.net.address=127.0.0.1, -Dgloom.net.steps=N,
    // -Dgloom.net.check=true (empreinte tous les 100 pas), -Dgloom.net.seed (manettes au hasard).
    static final String AUTO = System.getProperty("gloom.net");
    private static final boolean CHECK = Boolean.getBoolean("gloom.net.check");

    private final int w, h;
    private final boolean combat;
    private final String playerName;
    private final Supplier<AutoCloseable> multicast;

    private State state;
    private final Menu menu = new Menu();
    private PendingLink pending;
    private AutoCloseable hold;
    private NetPlay net;
    private Game game;
    private int noticeFrames;
    private int combatWins = 3;
    private int mode;                          // 1 à deux, 2 combat ; 0 : menu des joueurs reliés

    // déroulement d'une partie (comme Session.playTwo)
    private final int[] comMaps = {1, 2, 3, 4, 5, 6, 7, 8};
    private int comsLeft = 7;
    private final java.util.Random rnd = new java.util.Random();
    private boolean levelSync, storyWait, mapSync, overWait, prevFire = true;
    private String wait;

    // manettes au hasard (essais)
    private final java.util.Random bot = new java.util.Random(Long.getLong("gloom.net.seed", 1));
    private int botx, boty, botb, bots, botLeft, autoTick, totalSteps;

    /**
     * @param combat     combat (TWO PLAYER COMBAT) ou partie ensemble (TWO PLAYER GAME)
     * @param playerName nom montré à l'autre joueur
     * @param multicast  ce que le maître tient pendant qu'il attend (Android : verrou multicast), ou null
     */
    TwoPlayers(int w, int h, boolean combat, String playerName, Supplier<AutoCloseable> multicast) {
        this.w = w;
        this.h = h;
        this.combat = combat;
        this.playerName = playerName;
        this.multicast = multicast != null ? multicast : () -> null;
        this.mode = combat ? 2 : 1;
        if (AUTO != null) startConnect("host".equals(AUTO));
        else {
            menu.initList(w, h, combat ? "TWO PLAYER COMBAT" : "TWO PLAYER GAME",
                    "HOST GAME - PLAYER 1", "JOIN GAME - PLAYER 2", "CANCEL");
            state = State.ROLE;
        }
    }

    /** La partie en cours (null hors partie). */
    Game game() {
        return state == State.GAME ? game : null;
    }

    /** Texte d'attente à montrer par-dessus la scène 3D figée, ou null. */
    String waitText() {
        return wait;
    }

    /**
     * Une image.
     *
     * @param back Échap / Retour (front montant)
     * @param jx   manette locale (−1, 0, 1), {@code jb}/{@code js} −1 si tenus
     */
    Out frame(boolean up, boolean down, boolean fire, boolean back, int jx, int jy, int jb, int js) {
        wait = null;
        try {
            return switch (state) {
                case ROLE -> role(up, down, fire, back);
                case CONNECT -> connecting(fire, back);
                case LINKED_MENU -> linkedMenu(up, down, fire, back);
                case CHECKPOINT -> checkpoint(up, down, fire, back);
                case COMBAT_MENU -> combatMenu(up, down, fire, back);
                case CLIENT_WAIT -> clientWait(fire, back);
                case GAME -> play(fire, back, jx, jy, jb, js);
                case NOTICE -> notice(fire, back);
                case DONE -> Out.DONE;
            };
        } catch (LinkException e) {
            showNotice(reason(e));
            return Out.SCREEN;
        }
    }

    /** Ferme la liaison (fermeture de la fenêtre, retour au menu). */
    void close() {
        closePending();
        if (net != null) { net.close(); net = null; }
        state = State.DONE;
    }

    // ------------------------------------------------------------------ menus de liaison

    private Out role(boolean up, boolean down, boolean fire, boolean back) {
        if (back) return finish();
        menu.update(up, down, fire);
        if (menu.selectedIndex == 0 || menu.selectedIndex == 1) startConnect(menu.selectedIndex == 0);
        else if (menu.selectedIndex == 2) return finish();
        else menu.render();
        return Out.SCREEN;
    }

    private void startConnect(boolean host) {
        LanGame lan = new LanGame("gloom", 1);
        String address = System.getProperty("gloom.net.address");
        state = State.CONNECT;
        try {
            hold = host ? multicast.get() : null;
            pending = host ? lan.host(playerName)
                    : address != null ? lan.join(playerName, address, LanGame.PORT) : lan.join(playerName);
        } catch (LinkException e) {
            closePending();
            showNotice(reason(e));
            return;
        } catch (Exception e) {
            closePending();
            showNotice("NETWORK UNAVAILABLE");
            return;
        }
        menu.initList(w, h, host ? "WAITING FOR PLAYER 2" : "LOOKING FOR PLAYER 1", "CANCEL");
        menu.render();
    }

    private Out connecting(boolean fire, boolean back) {
        if (back) { closePending(); return finish(); }
        menu.update(false, false, AUTO == null && fire);
        if (menu.selectedIndex == 0) { closePending(); return finish(); }
        if (pending.incompatible()) menu.header("OTHER PLAYER HAS ANOTHER VERSION");
        SerialLink l = pending.poll();
        if (l != null) {
            closePending();
            net = new NetPlay(l);
            if (net.master) masterChoose();
            else enterClientWait();
            return Out.SCREEN;
        }
        menu.render();
        return Out.SCREEN;
    }

    /** Le joueur 1 choisit : partie (point de contrôle), combat (série, vies), ou menu des reliés. */
    private void masterChoose() {
        if (AUTO != null) {
            if (mode == 1) send(1, 0, 0);
            else send(2, Integer.getInteger("gloom.net.series", 1), Integer.getInteger("gloom.net.wins", 3));
            return;
        }
        if (mode == 0) {
            menu.initList(w, h, "LINKED TO " + net.link.peerName().toUpperCase(Locale.ROOT),
                    "TWO PLAYER GAME", "TWO PLAYER COMBAT GAME", "UNLINK FROM REMOTE PLAYER");
            state = State.LINKED_MENU;
        } else if (mode == 1) enterCheckpoint();
        else enterCombatMenu();
        menu.render();
    }

    private Out linkedMenu(boolean up, boolean down, boolean fire, boolean back) {
        if (back) return finish();
        menu.update(up, down, fire);
        int c = menu.selectedIndex;
        if (c == 2) return finish();
        if (c == 0) { mode = 1; enterCheckpoint(); }
        else if (c == 1) { mode = 2; enterCombatMenu(); }
        menu.render();
        return Out.SCREEN;
    }

    private void enterCheckpoint() {
        java.util.List<String> labels = Progress.labels();
        int unlocked = Math.min(Progress.loadUnlocked(), labels.size());
        if (unlocked == 0) { send(1, 0, 0); return; }
        String[] items = new String[unlocked + 1];
        items[0] = "START NEW GAME";
        for (int i = 1; i <= unlocked; i++) items[i] = "CONTINUE FROM " + labels.get(i - 1);
        menu.initList(w, h, "", items);
        state = State.CHECKPOINT;
    }

    private Out checkpoint(boolean up, boolean down, boolean fire, boolean back) {
        if (back) return finish();
        menu.update(up, down, fire);
        if (menu.selectedIndex >= 0) send(1, menu.selectedIndex, 0);
        else menu.render();
        return Out.SCREEN;
    }

    private void enterCombatMenu() {
        menu.initList(w, h, "", "PLAY SPACEHULK SERIES", "PLAY GOTHIC TOMB SERIES", "PLAY HELL SERIES",
                "START WITH " + combatWins + " LIVES");
        state = State.COMBAT_MENU;
    }

    private Out combatMenu(boolean up, boolean down, boolean fire, boolean back) {
        if (back) return finish();
        menu.update(up, down, fire);
        if (menu.selectedIndex == 3) {
            combatWins = combatWins >= 9 ? 2 : combatWins + 1;
            menu.relabel(3, "START WITH " + combatWins + " LIVES");
            menu.selectedIndex = -1;
            menu.selectedAction = Menu.Action.NONE;
        } else if (menu.selectedIndex >= 0) {
            send(2, menu.selectedIndex + 1, combatWins);
            return Out.SCREEN;
        }
        menu.render();
        return Out.SCREEN;
    }

    /** Le joueur 1 envoie {type, a, b, retard} puis la partie commence. */
    private void send(int type, int a, int b) {
        int lag = net.measureLag();
        net.link.send(new byte[] {(byte) type, (byte) a, (byte) b, (byte) lag});
        startGame(type, a, b);
    }

    private void enterClientWait() {
        menu.initList(w, h, "WAITING FOR PLAYER 1", "UNLINK FROM REMOTE PLAYER");
        state = State.CLIENT_WAIT;
        menu.render();
    }

    private Out clientWait(boolean fire, boolean back) {
        if (back) return finish();
        menu.update(false, false, AUTO == null && fire);
        if (menu.selectedIndex == 0) return finish();
        byte[] c = net.read(4);
        if (c != null) {
            net.lag(c[3]);
            startGame(c[0], c[1] & 0xff, c[2] & 0xff);
            return Out.SCREEN;
        }
        menu.render();
        return Out.SCREEN;
    }

    // ------------------------------------------------------------------ la partie

    private void startGame(int type, int a, int b) {
        game = new Game();
        if (type == 2) game.bootCombat(w, h, !net.master, a, b);
        else game.bootTwo(w, h, !net.master, a);
        levelSync = game.phase == Game.Phase.PLAYING;
        storyWait = mapSync = overWait = false;
        prevFire = true;
        state = State.GAME;
    }

    private Out play(boolean fire, boolean back, int jx, int jy, int jb, int js) {
        if (AUTO != null) fire = autoFire();
        boolean edge = fire && !prevFire;
        prevFire = fire;
        switch (game.phase) {
            case PLAYING -> {
                if (levelSync) {
                    if (!net.sync()) { wait = "WAITING FOR OTHER PLAYER"; return Out.WAITING; }
                    net.startLevel();
                    levelSync = false;
                }
                if (back) net.quit();
                if (AUTO != null) { autoPad(); jx = botx; jy = boty; jb = botb; js = bots; }
                if (!net.step(jx, jy, jb, js)) return Out.WAITING;
                LevelScene before = game.scene;
                game.update(false);
                totalSteps++;
                if (CHECK && net.steps() % 100 == 0) checksum();
                if (game.scene != before && game.phase == Game.Phase.PLAYING) levelSync = true;
                if (AUTO != null && totalSteps >= Integer.getInteger("gloom.net.steps", 3000)) {
                    checksum();
                    return finish();
                }
                if (game.phase == Game.Phase.PLAYING && game.scene != null) return Out.STEPPED;
            }
            case STORY -> {
                if (back) return finish();                         // abandon : l'autre joueur est prévenu
                if (game.needCombatMap) combatMap();
                else {
                    if (edge) storyWait = true;
                    if (storyWait) {
                        if (net.sync()) {
                            storyWait = false;
                            prevFire = true;
                            game.storyAdvance();
                            if (game.phase == Game.Phase.PLAYING) levelSync = true;
                        } else wait = "WAITING FOR OTHER PLAYER";
                    }
                }
            }
            case OVER -> {
                if (edge || back) overWait = true;
                if (overWait) {
                    if (net.sync()) {                              // les deux ont quitté l'écran de fin
                        if (AUTO != null) return finish();
                        mode = 0;
                        game = null;
                        if (net.master) masterChoose();
                        else enterClientWait();
                        return Out.SCREEN;
                    }
                    wait = "WAITING FOR OTHER PLAYER";
                }
            }
        }
        if (game.phase == Game.Phase.PLAYING && game.scene != null) return Out.WAITING;
        game.render();
        if (wait != null) Font.drawCenteredBig(Screen.fb, w, h, h / 2 - 5, wait, 0xff0);
        return Out.SCREEN;
    }

    /** pickcombat : le maître tire la carte suivante (sans répétition) et l'envoie. */
    private void combatMap() {
        if (!mapSync) {
            if (!net.sync()) { wait = "WAITING FOR OTHER PLAYER"; return; }
            mapSync = true;
            if (net.master) {
                if (comsLeft == 0) comsLeft = 7;
                int i = rnd.nextInt(comsLeft);
                comsLeft--;
                int map = comMaps[i];
                comMaps[i] = comMaps[comsLeft];
                comMaps[comsLeft] = map;
                net.link.send(map);
                game.combatRound(map);
                mapSync = false;
                levelSync = true;
            }
        } else {
            byte[] map = net.read(1);
            if (map != null) { game.combatRound(map[0]); mapSync = false; levelSync = true; }
            else wait = "WAITING FOR OTHER PLAYER";
        }
    }

    // ------------------------------------------------------------------ fin, messages

    private Out finish() {
        close();
        return Out.DONE;
    }

    private void showNotice(String text) {
        closePending();
        if (net != null) { net.close(); net = null; }
        game = null;
        if (AUTO != null) { System.out.println("[net] " + text); state = State.DONE; return; }
        menu.initList(w, h, text, "OK");
        menu.render();
        noticeFrames = 150;
        state = State.NOTICE;
    }

    private Out notice(boolean fire, boolean back) {
        menu.update(false, false, fire);
        if (back || menu.selectedIndex == 0 || --noticeFrames <= 0) return finish();
        menu.render();
        return Out.SCREEN;
    }

    private void closePending() {
        if (pending != null) { pending.close(); pending = null; }
        if (hold != null) { try { hold.close(); } catch (Exception ignored) { } hold = null; }
    }

    private static String reason(LinkException e) {
        return switch (e.reason()) {
            case PEER_LEFT -> "OTHER PLAYER LEFT";
            case PEER_LOST -> "LINK LOST";
            case INCOMPATIBLE -> "OTHER PLAYER HAS ANOTHER VERSION";
            case NOT_FOUND -> "NO OTHER PLAYER FOUND";
            case FAILED -> "NETWORK UNAVAILABLE";
            default -> "LINK CLOSED";
        };
    }

    // ------------------------------------------------------------------ essais

    /** Empreinte de la partie, au même format que gloom-java (comparaison entre les deux portages). */
    private void checksum() {
        int hsh = Rng.MAIN.state() * 31 + World.framecnt;
        for (Obj o = World.objects.first(); o != null; o = World.objects.next(o)) {
            hsh = hsh * 31 + o.x;
            hsh = hsh * 31 + o.z;
            hsh = hsh * 31 + o.rotw();
            hsh = hsh * 31 + o.hitpoints;
            hsh = hsh * 31 + o.lives;
            hsh = hsh * 31 + o.logic.ordinal();
        }
        System.out.printf("[net] %s map=%s step=%d total=%d sum=%08x%n", net.master ? "P1" : "P2",
                game.currentMap, net.steps(), totalSteps, hsh);
    }

    private void autoPad() {
        if (--botLeft <= 0) {
            botLeft = 10 + bot.nextInt(40);
            botx = bot.nextInt(3) - 1;
            boty = bot.nextInt(4) == 0 ? 1 : -1;
            bots = bot.nextInt(4) == 0 ? -1 : 0;
        }
        botb = bot.nextInt(3) == 0 ? -1 : 0;
    }

    private boolean autoFire() {
        return (++autoTick / 10) % 2 == 0;
    }
}

import com.danil.trainhorror.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Чистая Java без AWT (работает на Android OpenJDK без libfontmanager.so):
// дампит Render.frame(g) для всех экранов игры в JSON, чтобы tools/render_preview.py
// нарисовал точные пиксель-в-пиксель PNG с реальными шрифтами Android.
public class RenderDump {
    static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }

    static void dump(Game g, File outDir, String name) throws Exception {
        List<DrawCmd> cmds = Render.frame(g);
        StringBuilder sb = new StringBuilder(cmds.size() * 96);
        sb.append("{\"w\":").append(Render.W).append(",\"h\":").append(Render.H).append(",\"cmds\":[");
        for (int i = 0; i < cmds.size(); i++) {
            DrawCmd d = cmds.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"t\":").append(d.type)
              .append(",\"x\":").append(d.x)
              .append(",\"y\":").append(d.y)
              .append(",\"w\":").append(d.w)
              .append(",\"h\":").append(d.h)
              .append(",\"r\":").append(d.radius)
              .append(",\"c\":").append(d.color)
              .append(",\"s\":").append(d.size)
              .append(",\"b\":").append(d.bold ? 1 : 0)
              .append(",\"ct\":").append(d.center ? 1 : 0);
            if (d.text != null) sb.append(",\"txt\":\"").append(esc(d.text)).append("\"");
            if (d.pts != null) {
                sb.append(",\"pts\":[");
                for (int k = 0; k < d.pts.length; k++) {
                    if (k > 0) sb.append(',');
                    sb.append(d.pts[k]);
                }
                sb.append(']');
            }
            sb.append('}');
        }
        sb.append("]}");
        File f = new File(outDir, name + ".json");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(sb.toString());
        }
        System.out.println("dumped " + name + " (" + cmds.size() + " cmds)");
    }

    static Game freshPlay(int seed, int scenario) {
        Game.Meta meta = new Game.Meta();
        meta.tickets = 23; meta.runs = 4; meta.wins = 1; meta.deaths = 3;
        meta.truth[0] = 3; meta.truth[1] = 2; meta.keepsake[1] = true; meta.chosenKeepsake = 1;
        meta.verbs[0] = true; meta.verbs[1] = true; meta.verbs[3] = true; meta.verbs[4] = true;
        meta.lastDeathWagon = 14;
        Game g = new Game(meta, seed);
        g.startRun();
        g.scenario = scenario;
        g.enterWagon(g.wagon);
        g.state = Game.PLAY; g.currentEvent = null;
        g.bannerT = 0; g.msgT = 0; g.transitionT = 0;
        return g;
    }

    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "build/render_json");
        out.mkdirs();

        // 01 menu (with active run so «Продолжить» is visible)
        Game g = freshPlay(7, 2);
        g.state = Game.MENU;
        dump(g, out, "01-menu");

        // 02 help
        g.state = Game.HELP;
        dump(g, out, "02-help");

        // 03 journal (with Wagon 0 unlocked to verify layout with all buttons)
        Game.Meta mj = new Game.Meta();
        mj.tickets = 23; mj.runs = 8; mj.wins = 5; mj.deaths = 3;
        for (int i = 0; i < 5; i++) { mj.truth[i] = 3; mj.keepsake[i] = true; mj.scenarioWin[i] = true; }
        mj.chosenKeepsake = 1; mj.verbs[0] = true; mj.verbs[3] = true; mj.upgrades[0] = 3; mj.lastDeathWagon = 14;
        Game gj = new Game(mj, 7);
        gj.state = Game.JOURNAL;
        dump(gj, out, "03-journal");

        // 04 intro
        g = freshPlay(7, 2);
        g.state = Game.INTRO;
        dump(g, out, "04-intro");

        // 05 corridor (near door 2)
        g = freshPlay(7, 2);
        g.cur().enemies.clear();
        g.cur().shortcut = true;
        g.px = Game.DOOR_X[1]; g.displayPx = g.px; g.facing = 1;
        g.cur().chalk[0] = true;
        dump(g, out, "05-corridor");

        // 06 combat (enemy hit + flash + conductor + gun + action)
        g = freshPlay(7, 0);
        g.cur().enemies.clear();
        g.px = 380; g.displayPx = 380; g.facing = 1;
        g.gun = true; g.ammo = 3; g.weapon = "Труба"; g.weaponDur = 4;
        Game.Enemy foe = new Game.Enemy(-1, 560, 42, 30, 10);
        foe.maxHp = 60; foe.flashT = 0.25f; foe.staggerT = 0.30f; foe.windup = 0.45f;
        g.cur().enemies.add(foe);
        g.mWagon = g.wagon; g.mLoc = -1; g.mX = 830;
        g.attackT = 0.20f;
        g.burst(560, 500, 0xFFB03030, 14);
        g.floatText(616, 250, "-18", 0xFFFFD94D);
        g.msg("Попадание. Оно не кричит. Оно смотрит.");
        dump(g, out, "06-combat");

        // 07 compartments (all 5 unique backgrounds!)
        int[] decors = {1, 3, 5, 8, 4};
        String[] dnames = {"07-comp-default", "07b-comp-kid", "07c-comp-wedding", "07d-comp-military", "07e-comp-burnt"};
        for (int i = 0; i < decors.length; i++) {
            g = freshPlay(7 + i, i % 5);
            g.comp = 1; g.cur().decor[1] = decors[i]; g.cur().compActionDone[1] = false;
            g.cur().enemies.clear(); g.cur().loot.clear();
            g.cur().loot.add(new Game.Loot(1, 430, i == 0 ? "key" : "med"));
            g.px = 540; g.displayPx = 540; g.facing = -1; g.hidden = false;
            g.mWagon = g.wagon + 3;
            dump(g, out, dnames[i]);
        }

        // 08 hide (Conductor enters compartment from right door and walks toward bunk)
        g = freshPlay(7, 1);
        g.comp = 1; g.cur().decor[1] = 5; g.cur().enemies.clear();
        g.hidden = true; g.breathT = 1.6f;
        g.mWagon = g.wagon; g.mLoc = 1; g.mX = 480;
        g.msg("Не дышишь. Фонарь качается рядом.");
        dump(g, out, "08-hide");

        // 09 dark
        g = freshPlay(7, 3);
        g.comp = 1; g.cur().decor[1] = 4; g.cur().enemies.clear();
        g.flashlight = false; g.battery = 0; g.px = 520; g.displayPx = 520;
        g.msg("Фонарь не включается: батарейки сели.");
        dump(g, out, "09-dark");

        // 10 event
        g = freshPlay(7, 2);
        g.comp = 1; g.cur().decor[1] = 3; g.triggerEvent(); g.eventT = 0;
        dump(g, out, "10-event");

        // 11 locomotive
        g = freshPlay(7, 3);
        g.wagon = 1; g.comp = -1; g.memories = 4; g.locomotive(); g.eventT = 0;
        dump(g, out, "11-locomotive");

        // 12 end win
        g.chooseEvent(0);
        dump(g, out, "12-end-win");

        // 13 end death
        Game gd = freshPlay(3, 4);
        gd.die("Контролёр нашёл тебя в купе 2.");
        dump(gd, out, "13-end-death");

        // 14 smoking room
        g = freshPlay(7, 0);
        g.enterSmoking(g.wagon - 1);
        g.px = 500; g.displayPx = 500; g.transitionT = 0;
        dump(g, out, "14-smoking");

        // 15 wagon 0
        g = freshPlay(7, 4);
        g.wagonZero(); g.eventT = 0;
        dump(g, out, "15-wagon0");
    }
}

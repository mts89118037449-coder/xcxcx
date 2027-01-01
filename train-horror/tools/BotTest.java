import com.danil.trainhorror.*;
import java.util.*;

// Финальный автопрогон 1.0+10: ровно 10 реалистичных забегов (человеческая задержка реакции ~0.25с,
// без идеальных фрейм-перфект уклонений, честные анимации дверей и физическое столкновение).
// Проверяет: ноль ходьбы спиной вперёд, ноль повторов событий, ноль софтлоков/телепортов/OOB.
public class BotTest {
    static int failures = 0;
    static void fail(String s) { failures++; System.out.println("  FAIL " + s); }

    public static void main(String[] args) {
        int runs = 10, wins = 0, deaths = 0, bestWagon = 99;
        int totalSteps = 0, totalWagons = 0, totalCtrlApps = 0, totalCtrlDodges = 0;
        double totalWarnLead = 0; int warnSamples = 0;
        double sumEndHp = 0, sumEndFood = 0, sumEndMed = 0, sumEndBat = 0;
        Map<String, Integer> causeCounts = new TreeMap<>();
        int dEarly = 0, dMid = 0, dLate = 0;
        int softlocks = 0, teleports = 0, oob = 0, backWalks = 0, eventRepeats = 0;

        for (int seed = 1; seed <= runs; seed++) {
            Game.Meta meta = new Game.Meta();
            Game g = new Game(meta, seed * 1000 + 17);
            g.instantTransitions = false;
            if (g.state != Game.MENU) fail("seed " + seed + ": старт не в меню");
            g.startRun();
            if (g.state != Game.INTRO) fail("seed " + seed + ": после старта не интро");
            g.state = Game.PLAY; g.enterWagon(g.wagon); g.state = Game.PLAY; g.currentEvent = null; g.displayPx = g.px;
            int start = g.wagon;
            Set<String> seenEvents = new HashSet<>();
            List<Integer> wagonTypes = new ArrayList<>();
            int lastType = -1, steps = 0, lastCtrlApp = 0;
            boolean exercisedFirstWagon = false; Set<Integer> triedComps = new HashSet<>();
            float prevPx = g.px, prevMX = g.mX;
            int prevComp = g.comp, prevWagon = g.wagon, prevMLoc = g.mLoc, prevMState = g.mState;
            boolean prevSmoking = g.smoking;
            float enemyReactT = 0f, ctrlReactT = 0f;
            Random botRnd = new Random(seed * 97L + 13L);

            while (g.state != Game.END && steps < 60000) {
                steps++;
                float dt = 0.05f;
                if (g.state == Game.NOTE) { g.closeNote(); g.tick(dt); continue; }
                if (g.state == Game.EVENT) {
                    if (g.currentEvent != null && !g.endingChoice) {
                        if (seenEvents.contains(g.currentEvent.title)) {
                            eventRepeats++;
                            fail("seed " + seed + ": событие повторилось: " + g.currentEvent.title);
                        }
                        seenEvents.add(g.currentEvent.title);
                    }
                    g.chooseEvent(botRnd.nextInt(g.endingChoice ? 2 : 2));
                    g.tick(dt); continue;
                }
                if (g.state != Game.PLAY) { g.tick(dt); continue; }
                Game.Wagon w = g.cur();
                if (w == null) { fail("seed " + seed + ": нет текущего вагона"); break; }
                if (w.type != lastType) { wagonTypes.add(w.type); lastType = w.type; }
                Set<Integer> decor = new HashSet<>();
                for (int d : w.decor) decor.add(d);
                if (decor.size() != 4) fail("seed " + seed + ": обстановка купе повторяется в вагоне " + g.wagon);

                if (g.mAppearances > lastCtrlApp) {
                    lastCtrlApp = g.mAppearances;
                    if (g.lastWarnLeadSec > 0) { totalWarnLead += g.lastWarnLeadSec; warnSamples++; }
                }

                // Батарейка на низком заряде.
                if (g.battery < 22f && g.batteries > 0 && !g.hidden && g.doorAnimT <= 0) g.swapBattery();

                if (g.doorAnimT > 0 || g.hideDir != 0) {
                    g.tick(dt);
                    prevPx = g.px; prevComp = g.comp; prevWagon = g.wagon; prevSmoking = g.smoking;
                    prevMX = g.mX; prevMLoc = g.mLoc; prevMState = g.mState;
                    continue;
                }
                if ((g.bleeding || g.limp) && g.med > 0) g.useMed();
                else if (g.bleeding && "belt".equals(g.tool)) g.useTool();
                if (g.cold > 65f && g.comp >= 0 && g.isClassicComp() && !w.teaDone[g.comp]) g.drinkTea();

                if (g.smoking) {
                    if (!g.smokeRested && g.hp < 75 && g.destX < 0) {
                        if (g.px > 260 && g.px < 740) g.action();
                        else g.goTo(500, true);
                    } else if (g.destX < 0) {
                        g.goTo(880, true);
                    }
                    g.tick(dt);
                    prevPx = g.px; prevComp = g.comp; prevWagon = g.wagon; prevSmoking = g.smoking;
                    prevMX = g.mX; prevMLoc = g.mLoc; prevMState = g.mState;
                    continue;
                }

                boolean ctrlDanger = (g.mState == Game.M_WARNING || (g.mState >= Game.M_ENTER && g.mState != Game.M_LEAVE));
                boolean enemyHere = g.enemyHere();

                if (g.hidden) {
                    if (g.flashlight) g.toggleFlashlight();
                    g.holdBreath();
                    g.tick(dt);
                    if (g.mState == Game.M_COOLDOWN || g.mState == Game.M_LEAVE) {
                        if (steps % 20 == 0) g.action();
                    }
                } else if (g.mState == Game.M_WINDUP && g.mLoc == g.comp && Math.abs(g.mX - g.px) < 120f) {
                    // Человеческая задержка реакции ~0.35с, не каждый замах успевает.
                    ctrlReactT += dt;
                    if (ctrlReactT >= 0.35f && g.dodgeCd <= 0 && g.stamina >= 16) {
                        if (botRnd.nextFloat() < 0.72f) {
                            g.dodge(g.mX > g.px ? -1 : 1);
                            totalCtrlDodges++;
                        }
                        ctrlReactT = 0f;
                    }
                    g.tick(dt);
                } else {
                    ctrlReactT = 0f;
                    if (ctrlDanger && g.comp >= 0) {
                        if (g.destX < 0 && g.px > 310) g.goTo(220, false);
                        else if (g.px <= 310) { if (g.flashlight) g.toggleFlashlight(); g.hide(); }
                        g.tick(dt);
                    } else if (enemyHere) {
                        Game.Enemy e = null;
                        for (Game.Enemy en : w.enemies) if (!en.dead && en.loc == g.comp) e = en;
                        if (e != null && e.animState == Game.E_WINDUP) {
                            enemyReactT += dt;
                            if (enemyReactT >= 0.28f) {
                                // Реалистичный игрок иногда блокирует, иногда уклоняется, иногда пропускает удар.
                                float roll = botRnd.nextFloat();
                                if (roll < 0.35f && g.dodgeCd <= 0 && g.stamina >= 16) g.dodge(e.x > g.px ? -1 : 1);
                                else if (roll < 0.65f && g.blockT <= 0 && g.stamina >= 8) g.block();
                                enemyReactT = 0f;
                            }
                        } else {
                            enemyReactT = 0f;
                            if (g.hp < 44 && g.med > 0) g.useMed();
                            else if (g.hp < 44 && g.food > 0) g.useFood();
                            if (e != null && g.gun && g.ammo > 0 && Math.abs(e.x - g.px) > 150) {
                                g.facing = e.x > g.px ? 1 : -1; g.shoot();
                            } else if (e != null && g.destX < 0 && !g.pendingAttack) {
                                g.tapEnemy(e);
                            }
                        }
                        g.tick(dt);
                    } else if (g.comp >= 0) {
                        triedComps.add(g.comp);
                        if (!g.compActionLabel().isEmpty() && g.destX < 0) g.doCompAction();
                        else {
                            Game.Loot loot = null;
                            for (Game.Loot l : w.loot) if (!l.taken && l.comp == g.comp) loot = l;
                            if (loot != null && g.destX < 0) g.goTo(loot.x, true);
                            else if (g.destX < 0) g.goTo(Game.EXIT_X, true);
                        }
                        g.tick(dt);
                    } else {
                        if (!g.flashlight && g.battery > 0) g.toggleFlashlight();
                        if (g.food > 0 && g.hp < 52) g.useFood();
                        if (g.med > 0 && g.hp < 42) g.useMed();
                        boolean needKey = w.locked && !w.unlocked && g.keys == 0;
                        if (g.destX < 0) {
                            if (!exercisedFirstWagon && g.wagon == start) {
                                int next = -1;
                                for (int i = 0; i < 4; i++) if (!triedComps.contains(i)) { next = i; break; }
                                if (next >= 0) g.goTo(Game.DOOR_X[next], true);
                                else exercisedFirstWagon = true;
                            }
                            if (exercisedFirstWagon || g.wagon != start) {
                                if (needKey) {
                                    int kc = -1;
                                    for (Game.Loot l : w.loot) if (l.kind.equals("key") && !l.taken) kc = l.comp;
                                    if (kc >= 0) g.goTo(Game.DOOR_X[kc], true);
                                    else g.goTo(915, true);
                                } else if (ctrlDanger) {
                                    g.goTo(Game.DOOR_X[1], true);
                                } else {
                                    g.goTo(915, true);
                                }
                            }
                        }
                        g.tick(dt);
                    }
                }

                // Инварианты каждый тик: границы, телепорты, ЗАПРЕТ ходьбы спиной вперёд!
                if (g.px < 60 || g.px > 940) { oob++; fail("seed " + seed + ": герой за экраном px=" + g.px); }
                boolean transition = (g.comp != prevComp) || (g.wagon != prevWagon) || (g.smoking != prevSmoking);
                if (!transition && Math.abs(g.px - prevPx) > 130) {
                    teleports++; fail("seed " + seed + ": телепорт героя " + prevPx + " -> " + g.px);
                }
                if (g.mWagon == g.wagon && g.mLoc == prevMLoc && g.mState == prevMState
                        && g.mState >= Game.M_ENTER && g.mState != Game.M_WINDUP && g.mState != Game.M_PUNCH) {
                    float mdx = g.mX - prevMX;
                    if (Math.abs(mdx) > 0.5f && (mdx > 0 ? 1 : -1) != g.mFacing) {
                        backWalks++;
                        fail("seed " + seed + ": Контролёр идёт спиной вперёд! mdx=" + mdx + " mFacing=" + g.mFacing);
                    }
                }
                prevPx = g.px; prevComp = g.comp; prevWagon = g.wagon; prevSmoking = g.smoking;
                prevMX = g.mX; prevMLoc = g.mLoc; prevMState = g.mState;
                if (g.hp > 100 || g.sanity > 100) fail("seed " + seed + ": ресурсы вне диапазона");
            }

            if (g.state != Game.END) { softlocks++; fail("seed " + seed + ": забег не завершился за " + steps + " шагов"); }
            for (int i = 1; i < wagonTypes.size(); i++)
                if (wagonTypes.get(i).equals(wagonTypes.get(i - 1)))
                    fail("seed " + seed + ": тип вагона повторился подряд");

            totalSteps += steps;
            totalWagons += Math.max(1, g.wagonsPassed);
            totalCtrlApps += g.mAppearances;
            sumEndHp += Math.max(0, g.hp);
            sumEndFood += g.food; sumEndMed += g.med; sumEndBat += g.battery;
            bestWagon = Math.min(bestWagon, g.wagon);
            if (g.won) wins++;
            else {
                deaths++;
                if (g.wagon >= 21) dEarly++; else if (g.wagon >= 11) dMid++; else dLate++;
                String cause = g.endText.contains("Контролёр") ? "Контролёр"
                    : g.endText.contains("Рассудок") ? "Рассудок"
                    : g.endText.contains("Ловушка") ? "Ловушка"
                    : g.endText.contains("Событие") ? "Событие"
                    : "Враг сценария";
                causeCounts.put(cause, causeCounts.getOrDefault(cause, 0) + 1);
            }
            System.out.printf(Locale.US, "seed %2d: start=%2d -> end=%2d %-6s | steps=%5d | ctrl=%d | hp=%3.0f food=%d med=%d bat=%3.0f%%%n",
                seed, start, g.wagon, g.won ? "WIN" : "DEATH", steps, g.mAppearances, Math.max(0, g.hp), g.food, g.med, g.battery);
        }

        double winPct = wins * 100.0 / runs;
        double avgMin = (totalSteps * 0.05) / 60.0 / runs;
        double avgWagons = totalWagons / (double) runs;
        double ctrlPerWagon = totalWagons > 0 ? totalCtrlApps / (double) totalWagons : 0;
        double avgWarn = warnSamples > 0 ? totalWarnLead / warnSamples : 0;

        System.out.println("=== FINAL BOT SUMMARY (1.0+11, 10 realistic runs) ===");
        System.out.printf(Locale.US, "Runs: %d | Wins: %d (%.1f%%) | Deaths: %d | Best wagon: %d%n",
            runs, wins, winPct, deaths, bestWagon);
        System.out.printf(Locale.US, "Avg run: %.1f steps (%.2f min), %.2f wagons passed%n",
            totalSteps / (double) runs, avgMin, avgWagons);
        System.out.printf(Locale.US, "Avg ending resources: hp=%.1f, food=%.1f, med=%.1f, bat=%.1f%%%n",
            sumEndHp / runs, sumEndFood / runs, sumEndMed / runs, sumEndBat / runs);
        System.out.printf(Locale.US, "Deaths by wagon zone: 21..30=%d, 11..20=%d, 1..10=%d%n",
            dEarly, dMid, dLate);
        System.out.println("Deaths by cause: " + causeCounts);
        System.out.printf(Locale.US, "Controller: %d total apps (%.3f / wagon), avg warn lead %.2fs, windup dodges %d%n",
            totalCtrlApps, ctrlPerWagon, avgWarn, totalCtrlDodges);
        System.out.printf(Locale.US, "Integrity: softlocks=%d, teleports=%d, oob=%d, backWalks=%d, eventRepeats=%d, failures=%d%n",
            softlocks, teleports, oob, backWalks, eventRepeats, failures);
        if (failures > 0) System.exit(1);
    }
}

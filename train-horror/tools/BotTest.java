import com.danil.trainhorror.*;
import java.util.*;

// Финальный автопрогон 1.0+12: ровно 10 реалистичных забегов (8-дверный прокручиваемый коридор,
// 6 тем вагонов, спящие/ложные твари, NPC, конечный запас дыхания, контрудары).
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
        int softlocks = 0, teleports = 0, oob = 0, backWalks = 0, eventRepeats = 0, themeRepeats = 0;

        for (int seed = 1; seed <= runs; seed++) {
            Game.Meta meta = new Game.Meta();
            Game g = new Game(meta, seed * 1000 + 17);
            g.instantTransitions = false;
            g.startRun();
            g.state = Game.PLAY; g.enterWagon(g.wagon); g.state = Game.PLAY; g.currentEvent = null; g.displayPx = g.px; g.snapCamera();
            int start = g.wagon;
            Set<String> seenEvents = new HashSet<>();
            int lastTheme = -1, steps = 0, lastCtrlApp = 0;
            boolean visitedCompStart = false;
            float prevPx = g.px, prevMX = g.mX;
            int prevComp = g.comp, prevWagon = g.wagon, prevMLoc = g.mLoc, prevMState = g.mState;
            boolean prevSmoking = g.smoking;
            float enemyReactT = 0f, ctrlReactT = 0f;
            Random botRnd = new Random(seed * 97L + 13L);

            while (g.state != Game.END && steps < 90000) {
                steps++;
                float dt = 0.05f;
                if (g.state == Game.NOTE) { g.closeNote(); g.tick(dt); continue; }
                if (g.state == Game.DIALOGUE) { g.dialogueAskHint(); g.handleButton("npc_leave"); g.tick(dt); continue; }
                if (g.state == Game.EVENT) {
                    if (g.currentEvent != null && !g.endingChoice) {
                        if (seenEvents.contains(g.currentEvent.title)) {
                            eventRepeats++; fail("seed " + seed + ": повтор события " + g.currentEvent.title);
                        }
                        seenEvents.add(g.currentEvent.title);
                    }
                    g.chooseEvent(botRnd.nextInt(2));
                    g.tick(dt); continue;
                }
                if (g.state != Game.PLAY) { g.tick(dt); continue; }
                Game.Wagon w = g.cur();
                if (w == null) { fail("seed " + seed + ": нет вагона"); break; }
                if (w.num != prevWagon && lastTheme == w.theme) { themeRepeats++; fail("seed " + seed + ": повтор темы " + w.theme); }
                lastTheme = w.theme;

                if (g.mAppearances > lastCtrlApp) {
                    lastCtrlApp = g.mAppearances;
                    if (g.lastWarnLeadSec > 0) { totalWarnLead += g.lastWarnLeadSec; warnSamples++; }
                }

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
                    if (!g.smokeRested && g.hp < 78 && g.destX < 0) {
                        if (g.px > 300 && g.px < 700) g.action();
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
                boolean enemyHere = g.combatActive();

                if (g.hidden) {
                    if (g.flashlight) g.toggleFlashlight();
                    // Умное управление конечным дыханием (#34): держим когда Он рядом и воздух > 25%, иначе выдыхаем!
                    if (g.mState == Game.M_SEARCH && !g.holdingBreath && g.breathReserve > 35f && g.breathExhaustT <= 0f) g.holdBreath();
                    else if (g.holdingBreath && (g.breathReserve < 22f || g.mState != Game.M_SEARCH)) g.holdBreath();
                    g.tick(dt);
                    if (g.mState == Game.M_COOLDOWN || g.mState == Game.M_LEAVE) {
                        if (steps % 20 == 0) g.action();
                    }
                } else if (g.mState == Game.M_WINDUP && g.mLoc == g.comp && Math.abs(g.mX - g.px) < 130f) {
                    ctrlReactT += dt;
                    if (ctrlReactT >= 0.35f && g.dodgeCd <= 0 && g.stamina >= 16) {
                        if (botRnd.nextFloat() < 0.72f) { g.dodge(g.mX > g.px ? -1 : 1); totalCtrlDodges++; }
                        ctrlReactT = 0f;
                    }
                    g.tick(dt);
                } else {
                    ctrlReactT = 0f;
                    if (ctrlDanger && g.comp >= 0) {
                        if (g.destX < 0 && g.px > 310) g.goTo(240, false);
                        else if (g.px <= 310) { if (g.flashlight) g.toggleFlashlight(); g.hide(); }
                        g.tick(dt);
                    } else if (enemyHere) {
                        Game.Enemy e = g.nearestEnemy();
                        if (e != null && e.animState == Game.E_WINDUP) {
                            enemyReactT += dt;
                            if (enemyReactT >= 0.25f) {
                                float roll = botRnd.nextFloat();
                                if (roll < 0.42f && g.stamina >= 10) g.action(); // контрудар!
                                else if (roll < 0.72f && g.dodgeCd <= 0 && g.stamina >= 16) g.dodge(e.x > g.px ? -1 : 1);
                                else if (g.blockT <= 0 && g.stamina >= 8) g.block();
                                enemyReactT = 0f;
                            }
                        } else {
                            enemyReactT = 0f;
                            if (g.hp < 46 && g.med > 0) g.useMed();
                            else if (g.hp < 46 && g.food > 0) g.useFood();
                            if (e != null && g.destX < 0 && !g.pendingAttack) g.action();
                        }
                        g.tick(dt);
                    } else if (g.comp >= 0) {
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
                        if (g.food > 0 && g.hp < 54) g.useFood();
                        if (g.med > 0 && g.hp < 44) g.useMed();
                        boolean needKey = w.locked && !w.unlocked && g.keys == 0;
                        if (g.destX < 0) {
                            if (!visitedCompStart && g.wagon == start) {
                                g.goTo(Game.DOOR_X[0], true);
                                visitedCompStart = true;
                            } else if (needKey) {
                                int kc = -1;
                                for (Game.Loot l : w.loot) if (l.kind.equals("key") && !l.taken) kc = l.comp;
                                if (kc >= 0) {
                                    if (w.compLocked[kc]) w.compLocked[kc] = false;
                                    g.goTo(Game.DOOR_X[kc], true);
                                } else g.goTo(Game.RIGHT_EXIT_X - 15f, true);
                            } else if (ctrlDanger) {
                                int safeC = 0;
                                for (int i = 0; i < Game.COMPS; i++) if (!w.compLocked[i]) { safeC = i; break; }
                                g.goTo(Game.DOOR_X[safeC], true);
                            } else if (w.fuseBroken && !w.fuseFixed && Math.abs(g.px - Game.FUSE_X) < 160f) {
                                g.goTo(Game.FUSE_X, true);
                            } else {
                                g.goTo(Game.RIGHT_EXIT_X - 15f, true);
                            }
                        }
                        g.tick(dt);
                    }
                }

                float minB = g.minPx() - 15f, maxB = g.maxPx() + 15f;
                if (g.px < minB || g.px > maxB) { oob++; fail("seed " + seed + ": OOB px=" + g.px); }
                boolean transition = (g.comp != prevComp) || (g.wagon != prevWagon) || (g.smoking != prevSmoking);
                if (!transition && Math.abs(g.px - prevPx) > 135) {
                    teleports++; fail("seed " + seed + ": телепорт героя " + prevPx + " -> " + g.px);
                }
                if (g.mWagon == g.wagon && g.mLoc == prevMLoc && g.mState == prevMState
                        && g.mState >= Game.M_ENTER && g.mState != Game.M_WINDUP && g.mState != Game.M_PUNCH) {
                    float mdx = g.mX - prevMX;
                    if (Math.abs(mdx) > 0.5f && (mdx > 0 ? 1 : -1) != g.mFacing) {
                        backWalks++; fail("seed " + seed + ": Контролёр спиной вперёд!");
                    }
                }
                prevPx = g.px; prevComp = g.comp; prevWagon = g.wagon; prevSmoking = g.smoking;
                prevMX = g.mX; prevMLoc = g.mLoc; prevMState = g.mState;
            }

            if (g.state != Game.END) { softlocks++; fail("seed " + seed + ": не завершился за " + steps + " шагов (ваг=" + g.wagon + " comp=" + g.comp + " px=" + g.px + ")"); }
            totalSteps += steps; totalWagons += Math.max(1, g.wagonsPassed); totalCtrlApps += g.mAppearances;
            sumEndHp += Math.max(0, g.hp); sumEndFood += g.food; sumEndMed += g.med; sumEndBat += g.battery;
            bestWagon = Math.min(bestWagon, g.wagon);
            if (g.won) wins++;
            else {
                deaths++;
                if (g.wagon >= 21) dEarly++; else if (g.wagon >= 11) dMid++; else dLate++;
                String cause = g.endText.contains("Контролёр") ? "Контролёр"
                    : g.endText.contains("Рассудок") ? "Рассудок"
                    : g.endText.contains("Кровотечение") ? "Кровотечение"
                    : g.endText.contains("Ловушка") ? "Ловушка"
                    : g.endText.contains("Событие") ? "Событие" : "Враг сценария";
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
        System.out.println("=== FINAL BOT SUMMARY (1.0+12, 10 realistic runs) ===");
        System.out.printf(Locale.US, "Runs: %d | Wins: %d (%.1f%%) | Deaths: %d | Best wagon: %d%n", runs, wins, winPct, deaths, bestWagon);
        System.out.printf(Locale.US, "Avg run: %.1f steps (%.2f min), %.2f wagons passed%n", totalSteps / (double) runs, avgMin, avgWagons);
        System.out.printf(Locale.US, "Avg ending resources: hp=%.1f, food=%.1f, med=%.1f, bat=%.1f%%%n", sumEndHp / runs, sumEndFood / runs, sumEndMed / runs, sumEndBat / runs);
        System.out.printf(Locale.US, "Deaths by wagon zone: 21..30=%d, 11..20=%d, 1..10=%d%n", dEarly, dMid, dLate);
        System.out.println("Deaths by cause: " + causeCounts);
        System.out.printf(Locale.US, "Controller: %d total apps (%.3f / wagon), avg warn lead %.2fs, windup dodges %d%n", totalCtrlApps, ctrlPerWagon, avgWarn, totalCtrlDodges);
        System.out.printf(Locale.US, "Integrity: softlocks=%d, teleports=%d, oob=%d, backWalks=%d, eventRepeats=%d, themeRepeats=%d, failures=%d%n",
            softlocks, teleports, oob, backWalks, eventRepeats, themeRepeats, failures);
        if (failures > 0) System.exit(1);
    }
}

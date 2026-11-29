package com.isekai.combat.plugin;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.isekai.combat.plugin.combat.CombatSystem;
import com.isekai.combat.plugin.combat.Fighter;
import com.isekai.combat.plugin.golem.GolemBoss;
import com.isekai.combat.plugin.profile.Profile;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.shared.rules.CombatRules;
import com.isekai.combat.shared.rules.CombatRules.JobClass;
import com.isekai.combat.shared.rules.CombatRules.Stat;
import com.isekai.combat.shared.rules.Tuning;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

/** 05번 3장 상태창(K)·4장 훈련장 메뉴(J) 데이터와 화면에서 누른 버튼 처리 */
public final class UiService {

    private final IsekaiCombatPhase1Plugin plugin;
    private final CombatSystem cs;

    public UiService(IsekaiCombatPhase1Plugin plugin, CombatSystem cs) {
        this.plugin = plugin;
        this.cs = cs;
    }

    public static String skillName(String id) {
        return switch (id) {
            case Profile.SWORD_MASTERY -> "검류 숙련";
            case Profile.CHOGOSOK -> "초고속 베기";
            case Profile.FORWARD_THRUST -> "전진 찌르기";
            case Profile.TIP_RECOVERY -> "검끝 회수";
            case Profile.SWORDSMANSHIP -> "검술";
            default -> id;
        };
    }

    private static int unlock(String id) {
        int[] u = Tuning.get().skillUnlockLevel;
        return switch (id) {
            case Profile.SWORD_MASTERY -> u[0];
            case Profile.CHOGOSOK -> u[1];
            case Profile.FORWARD_THRUST -> u[2];
            case Profile.TIP_RECOVERY -> u[3];
            default -> 1;
        };
    }

    private static String effect(String id, int lv) {
        Tuning t = Tuning.get();
        if (lv <= 0) return "-";
        int i = Math.min(4, lv - 1);
        return switch (id) {
            case Profile.SWORD_MASTERY -> String.format(Locale.ROOT, "검을 들면 통제력 +%.0f, 기본 공격 스태미나 −%.0f%%", t.swordMasteryControl[i], t.swordMasteryStaminaCut[i] * 100);
            case Profile.CHOGOSOK -> String.format(Locale.ROOT, "피해 ×%.2f(곡선 ×%.2f), 재사용 %.1f초", t.chogosokDamage[i], t.chogosokDamage[i] * t.chogosokCurveDamageMult, t.chogosokCooldown[i]);
            case Profile.FORWARD_THRUST -> String.format(Locale.ROOT, "피해 ×%.2f(칼끝만), 도달 2.9블록", t.forwardThrustDamage[i]);
            case Profile.TIP_RECOVERY -> String.format(Locale.ROOT, "3틱 회수 + 준비 가드 %d틱, 스태미나 %.1f", t.readyGuardTicks[i], t.tipRecoveryStamina[i]);
            default -> "";
        };
    }

    private static String cost(String id, int lv) {
        Tuning t = Tuning.get();
        int i = Math.max(0, Math.min(4, lv - 1));
        return switch (id) {
            case Profile.CHOGOSOK -> String.format(Locale.ROOT, "스태미나 %.0f · 재사용 %.1f초", t.chogosokStamina, t.chogosokCooldown[i]);
            case Profile.FORWARD_THRUST -> String.format(Locale.ROOT, "스태미나 %.0f · 재사용 %.1f초", t.forwardThrustStamina, t.forwardThrustCooldown);
            case Profile.TIP_RECOVERY -> String.format(Locale.ROOT, "스태미나 %.1f · 재사용 %.1f초", t.tipRecoveryStamina[i], t.tipRecoveryCooldown);
            default -> "지속 효과";
        };
    }

    public JsonObject statusJson(Fighter f) {
        Profile pr = f.profile;
        f.recompute();
        CombatRules.Derived d = f.d;
        JsonObject o = new JsonObject();
        o.addProperty("name", f.player.getName());
        o.addProperty("job", pr.job.korean);
        o.addProperty("jobId", pr.job.name());
        o.addProperty("level", pr.level);
        o.addProperty("xp", pr.xp);
        o.addProperty("xpNext", CombatRules.xpToNext(pr.level));
        o.addProperty("statPoints", pr.statPoints);
        o.addProperty("skillPoints", pr.skillPoints);
        o.addProperty("investNoAsk", pr.investNoAsk);
        JsonArray stats = new JsonArray();
        Tuning t = Tuning.get();
        for (Stat s : Stat.values()) {
            JsonObject so = new JsonObject();
            int base = pr.stat(s);
            int bonus = CombatRules.classBonus(pr.job, s);
            so.addProperty("id", s.name());
            so.addProperty("name", s.korean);
            so.addProperty("base", base);
            so.addProperty("bonus", bonus);
            so.addProperty("source", bonus != 0 ? pr.job.korean : "");
            so.addProperty("final", CombatRules.round1(d.effective.get(s)));
            so.addProperty("tooltip", tooltip(f, s));
            stats.add(so);
        }
        o.add("stats", stats);
        JsonObject dv = new JsonObject();
        dv.addProperty("control", d.control);
        dv.addProperty("maxHp", CombatRules.round1(d.maxHp));
        dv.addProperty("maxDef", CombatRules.round1(d.maxDef));
        dv.addProperty("maxStamina", CombatRules.round1(d.maxStamina));
        dv.addProperty("speedCap", d.speedCap);
        dv.addProperty("powerCap", d.powerCap);
        dv.addProperty("reveal", String.format(Locale.ROOT, "준비 시작 후 %.2f초", d.revealDelayTicks / 20.0));
        dv.addProperty("autoDodge", f.eff(Stat.AGI) >= t.golemAttackGrade + 20 ? "철골렘 상대 가능" : "철골렘 상대 불가(민첩 " + (t.golemAttackGrade + 20) + " 필요)");
        dv.addProperty("insightTier", d.insightTier);
        dv.addProperty("curveMax", CombatRules.round1(CombatRules.curveMaxDeg(d.controlRaw)));
        dv.addProperty("staggerLimit", CombatRules.round1(d.staggerLimit));
        o.add("derived", dv);
        JsonArray skills = new JsonArray();
        for (String id : Profile.SKILLS) {
            JsonObject so = new JsonObject();
            int lv = pr.skill(id);
            so.addProperty("id", id);
            so.addProperty("name", skillName(id));
            so.addProperty("level", lv);
            so.addProperty("unlock", unlock(id));
            String state = pr.job != JobClass.APPRENTICE_SWORDSMAN ? "견습검사 전용" : pr.level < unlock(id) ? "Lv" + unlock(id) + " 필요" : lv == 0 ? "배울 수 있음" : lv >= 5 ? "최고 단계" : "배움";
            so.addProperty("state", state);
            so.addProperty("locked", pr.job != JobClass.APPRENTICE_SWORDSMAN || pr.level < unlock(id));
            so.addProperty("current", effect(id, lv));
            so.addProperty("next", lv >= 5 ? "-" : effect(id, lv + 1));
            so.addProperty("cost", cost(id, Math.max(1, lv)));
            so.addProperty("pointCost", lv >= 5 ? 0 : CombatRules.skillLevelCost(lv + 1));
            so.addProperty("passive", Profile.SWORD_MASTERY.equals(id));
            skills.add(so);
        }
        o.add("skills", skills);
        JsonArray slots = new JsonArray();
        for (String s : pr.slots) slots.add(s);
        o.add("slots", slots);
        o.addProperty("chogosokForm", pr.chogosokDefaultForm);
        o.addProperty("curveUnlocked", d.controlRaw >= t.chogosokCurveControl);
        JsonArray prof = new JsonArray();
        for (String id : new String[]{Profile.SWORDSMANSHIP, Profile.CHOGOSOK, Profile.FORWARD_THRUST, Profile.TIP_RECOVERY}) {
            JsonObject po = new JsonObject();
            double sc = pr.prof(id);
            int st = CombatRules.proficiencyStage(sc);
            po.addProperty("id", id);
            po.addProperty("name", skillName(id));
            po.addProperty("score", sc);
            po.addProperty("stage", st);
            po.addProperty("stageName", CombatRules.PROFICIENCY_NAMES[st - 1]);
            int[] th = t.proficiencyThresholds;
            po.addProperty("prev", th[st - 1]);
            po.addProperty("next", st < th.length ? th[st] : -1);
            po.addProperty("effect", String.format(Locale.ROOT, "피해 +%.0f%% / 스태미나 −%.0f%%", CombatRules.proficiencyBonus(st) * 100, CombatRules.proficiencyBonus(st) * 100));
            prof.add(po);
        }
        o.add("proficiency", prof);
        JsonObject cond = new JsonObject();
        cond.addProperty("food", f.player.getFoodLevel());
        cond.addProperty("thirst", pr.thirst);
        cond.addProperty("fatigue", pr.fatigue);
        cond.addProperty("locked", pr.conditionsLocked);
        JsonArray pen = new JsonArray();
        if (d.hungry) pen.add("배고픔: 힘·민첩 −20%, 방어도 자연 회복 정지 — 음식을 먹으세요");
        if (d.thirsty) pen.add("목마름: 방어도 자연 회복 정지 — 물병을 마시세요");
        if (d.tired) pen.add("피로: 손재주·민첩 −15%, 통제력 −3 — 침대에서 쉬세요");
        cond.add("penalties", pen);
        o.add("conditions", cond);
        return o;
    }

    private String tooltip(Fighter f, Stat s) {
        CombatRules.Derived d = f.d;
        double v = d.effective.get(s);
        return switch (s) {
            case STR -> String.format(Locale.ROOT, "피해 ×%.2f / 힘 기어 상한 %d단 / 막는 힘 %.0f / 경직 한계 %.0f", CombatRules.strMult(v), d.powerCap,
                    CombatRules.blockPower(v, f.powerGear, false), d.staggerLimit);
            case AGI -> String.format(Locale.ROOT, "속도 기어 상한 %d단 / 이동 ×%.2f / 행동 ×%.2f / 예고 %.2f초 늦게 보임", d.speedCap, d.moveAgiBonus, d.actionAgiBonus, d.revealDelayTicks / 20);
            case VIT -> String.format(Locale.ROOT, "최대 체력 %.1f / 최대 스태미나 %.0f / 회복 초당 %.1f", d.maxHp, d.maxStamina, CombatRules.staminaRegen(v));
            case DEX -> String.format(Locale.ROOT, "통제력 %.1f / 급소 피해 ×%.2f / 휘기 최대 %.1f°", d.control, CombatRules.weakMult(v), CombatRules.curveMaxDeg(d.controlRaw));
            case DEF -> String.format(Locale.ROOT, "최대 방어도 %.0f", d.maxDef);
            case INSIGHT -> String.format(Locale.ROOT, "통찰 단계 %d", d.insightTier);
        };
    }

    public void sendStatus(Fighter f) {
        Net.send(f.player, new Proto.Writer(Proto.S2C_JSON).s("status").s(statusJson(f).toString()));
    }

    public JsonObject trainJson(Fighter f) {
        JsonObject o = statusJson(f);
        GolemBoss b = plugin.boss();
        JsonObject bo = new JsonObject();
        bo.addProperty("present", b.present());
        bo.addProperty("phase", b.phase);
        bo.addProperty("speed", b.speedMult);
        bo.addProperty("ai", !b.aiFrozen);
        bo.addProperty("invuln", b.invulnerable);
        o.add("boss", bo);
        DebugService.Toggles t = plugin.debug().of(f.id);
        JsonObject dbg = new JsonObject();
        dbg.addProperty("blade", t.blade);
        dbg.addProperty("hurtbox", t.hurtbox);
        dbg.addProperty("contact", t.contact);
        dbg.addProperty("path", t.path);
        dbg.addProperty("damageNumbers", f.showDamageNumbers);
        dbg.addProperty("insightMax", f.debugInsightMax);
        dbg.addProperty("lag", f.lagSimMs);
        dbg.addProperty("god", f.god);
        o.add("debug", dbg);
        JsonArray presets = new JsonArray();
        for (String p : f.profile.presets) presets.add(p == null ? "" : "저장됨");
        o.add("presets", presets);
        JsonObject sk = new JsonObject();
        for (String id : Profile.SKILLS) sk.addProperty(id, f.profile.skill(id));
        o.add("skillLevels", sk);
        return o;
    }

    public void sendTrain(Fighter f) {
        Net.send(f.player, new Proto.Writer(Proto.S2C_JSON).s("train").s(trainJson(f).toString()));
    }

    /** C2S "ui ..." */
    public void handle(Player p, String[] args) {
        Fighter f = cs.fighter(p);
        if (f == null || args.length < 2) return;
        Profile pr = f.profile;
        switch (args[1]) {
            case "status" -> sendStatus(f);
            case "train" -> sendTrain(f);
            case "invest" -> {
                if (args.length < 3) return;
                Stat s = Stat.valueOf(args[2]);
                if (pr.statPoints <= 0) { Net.toast(p, "스탯 포인트가 없습니다", 1); return; }
                if (pr.stat(s) >= 100) { Net.toast(p, s.korean + "은(는) 100이 최대입니다", 1); return; }
                pr.stats.put(s, pr.stat(s) + 1);
                pr.statPoints--;
                pr.save(plugin, p);
                Net.sound(p.getWorld(), Net.vec(p.getLocation()), "ui_stat_invest", 0.8f, 1f);
                f.recompute();
                cs.syncMaxHealth(f);
                sendStatus(f);
            }
            case "noask" -> { pr.investNoAsk = true; pr.save(plugin, p); }
            case "learn" -> {
                if (args.length < 3) return;
                String id = args[2];
                String err = learn(f, id);
                if (err != null) Net.toast(p, err, 1);
                else {
                    Net.sound(p.getWorld(), Net.vec(p.getLocation()), "ui_skill_learn", 0.9f, 1f);
                    Net.toast(p, skillName(id) + " " + pr.skill(id) + "단계", 0);
                }
                sendStatus(f);
            }
            case "slot" -> {
                if (args.length < 4) return;
                int idx = Integer.parseInt(args[2]);
                String id = args[3];
                if (idx < 0 || idx >= pr.slots.length) return;
                if (id.equals("none")) pr.slots[idx] = "";
                else {
                    if (pr.skill(id) <= 0 || Profile.SWORD_MASTERY.equals(id)) { Net.toast(p, "배운 액티브 스킬만 배치할 수 있습니다", 1); return; }
                    for (int i = 0; i < pr.slots.length; i++) if (id.equals(pr.slots[i])) pr.slots[i] = "";
                    pr.slots[idx] = id;
                }
                pr.save(plugin, p);
                sendStatus(f);
            }
            case "form" -> {
                int form = Integer.parseInt(args[2]);
                if (form != 0 && f.d.controlRaw < Tuning.get().chogosokCurveControl) { Net.toast(p, String.format(Locale.ROOT, "통제력 16 필요, 현재 %.1f", f.d.control), 1); return; }
                pr.chogosokDefaultForm = Math.max(0, Math.min(2, form));
                pr.save(plugin, p);
                sendStatus(f);
            }
            case "confirm" -> {
                if (args.length >= 3 && args[2].equals("class_change")) classChange(f);
            }
            default -> {}
        }
    }

    public String learn(Fighter f, String id) {
        Profile pr = f.profile;
        if (pr.job != JobClass.APPRENTICE_SWORDSMAN) return "견습검사만 배울 수 있습니다";
        if (pr.level < unlock(id)) return "Lv" + unlock(id) + " 필요";
        int lv = pr.skill(id);
        if (lv >= 5) return "이미 최고 단계입니다";
        int c = CombatRules.skillLevelCost(lv + 1);
        if (pr.skillPoints < c) return "스킬 포인트가 부족합니다(필요 " + c + ")";
        pr.skillPoints -= c;
        pr.skillLevels.put(id, lv + 1);
        if (lv == 0) pr.placeDefaultSlot(id);
        pr.save(plugin, f.player);
        return null;
    }

    /** 전직서 우클릭 → 확인 창 → 전직 */
    public void requestClassChange(Player p) {
        Fighter f = cs.fighter(p);
        if (f == null) return;
        if (f.profile.job == JobClass.APPRENTICE_SWORDSMAN) { Net.toast(p, "이미 견습검사입니다", 1); return; }
        Net.send(p, new Proto.Writer(Proto.S2C_CONFIRM).s("class_change").s("견습검사로 전직합니다. 같은 검으로 검사 보정을 받게 됩니다. 계속할까요?"));
    }

    private void classChange(Fighter f) {
        Player p = f.player;
        if (f.profile.job == JobClass.APPRENTICE_SWORDSMAN) return;
        ItemStack[] inv = p.getInventory().getContents();
        boolean consumed = false;
        for (int i = 0; i < inv.length; i++) {
            if (Items.SCROLL.equals(Items.id(inv[i]))) {
                ItemStack s = inv[i];
                s.setAmount(s.getAmount() - 1);
                p.getInventory().setItem(i, s.getAmount() <= 0 ? null : s);
                consumed = true;
                break;
            }
        }
        if (!consumed) { Net.toast(p, "전직서가 없습니다", 1); return; }
        int before = f.profile.skillPoints;
        cs.changeClass(f, JobClass.APPRENTICE_SWORDSMAN);
        Net.sound(p.getWorld(), Net.vec(p.getLocation()), "ui_skill_learn", 1f, 0.9f);
        Net.toast(p, "견습검사로 전직했습니다! 스킬 포인트 +" + (f.profile.skillPoints - before), 0);
        sendStatus(f);
    }
}

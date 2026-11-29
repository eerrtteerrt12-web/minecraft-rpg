package com.isekai.combat.gen;

import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.GeoSkeleton;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 개발용 미리보기: 만들어진 모션 파일을 실제 판독기(MotionTrack/RigPose)로 읽어 옆·앞 모습 + 칼을 그림 한 장에 그린다.
 * gradlew :shared:previewPoses → build-logs/pose-preview-*.png (게임에는 쓰지 않음)
 */
final class PosePreview {
    public static void main(String[] args) throws Exception {
        String out = args[0];
        String[][] sheets = {
                {"combo", "slash_1:0,2,4,5,6,7,8,9,13", "slash_2:0,3,4,5,6,7,8,12", "slash_3:0,3,6,7,8,9,10,11,16"},
                {"move", "idle_chudan:0,20", "walk_stance:0,5,10,15", "run_stance:0,3,6,9", "draw:0,3,6,8,10", "thrust:0,3,4,5,6,9"},
        };
        for (String[] sheet : sheets) render(out, sheet);
    }

    static void render(String outDir, String[] sheet) throws Exception {
        List<Object[]> frames = new ArrayList<>();
        for (int i = 1; i < sheet.length; i++) {
            String[] p = sheet[i].split(":");
            for (String t : p[1].split(",")) frames.add(new Object[]{p[0], Double.parseDouble(t)});
        }
        int cell = 200, cols = 9;
        int rows = 0;
        for (int i = 1; i < sheet.length; i++) rows++;
        BufferedImage img = new BufferedImage(cols * cell, rows * cell * 2, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(34, 36, 42));
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        MotionTrack.Assets as = MotionTrack.assets();
        int row = -1;
        String last = null;
        int col = 0;
        for (Object[] f : frames) {
            String clip = (String) f[0];
            if (!clip.equals(last)) { row++; col = 0; last = clip; }
            double t = (double) f[1];
            MotionTrack tr = as.tracks.get(clip);
            RigPose pose = tr.pose(t, 0, 0, 0, 0);
            var blade = tr.bladeFromPose(pose, t);
            boolean active = t >= tr.activeStartTick() && t <= tr.activeEndTick() && tr.activeEndTick() < tr.totalTicks();
            for (int view = 0; view < 2; view++) {
                int ox = col * cell, oy = (row * 2 + view) * cell;
                g.setColor(new Color(60, 62, 70));
                g.drawLine(ox, oy + cell - 20, ox + cell, oy + cell - 20);
                drawRig(g, as.rig, pose, ox + cell / 2, oy + cell - 20, view);
                Vec3 h = blade.hiltPos(), tp = blade.tipPos();
                int[] a = proj(h, ox + cell / 2, oy + cell - 20, view), b = proj(tp, ox + cell / 2, oy + cell - 20, view);
                g.setStroke(new BasicStroke(4));
                g.setColor(active ? new Color(255, 214, 90) : new Color(220, 226, 236));
                g.drawLine(a[0], a[1], b[0], b[1]);
                g.setStroke(new BasicStroke(1));
                g.setColor(Color.WHITE);
                g.drawString(clip + " t=" + (int) t + (view == 0 ? " 옆" : " 앞") + (active ? " ★" : ""), ox + 4, oy + 14);
            }
            col++;
        }
        g.dispose();
        File o = new File(outDir, "pose-preview-" + sheet[0] + ".png");
        o.getParentFile().mkdirs();
        ImageIO.write(img, "png", o);
        System.out.println("미리보기: " + o);
    }

    /** view 0 = 오른쪽에서 본 옆모습(앞 = 화면 오른쪽), 1 = 앞에서 본 모습(캐릭터 오른쪽 = 화면 왼쪽) */
    static int[] proj(Vec3 p, int cx, int groundY, int view) {
        double s = 62;
        double x = view == 0 ? p.z() : -p.x();
        return new int[]{(int) (cx + x * s), (int) (groundY - p.y() * s)};
    }

    static void drawRig(Graphics2D g, GeoSkeleton sk, RigPose pose, int cx, int gy, int view) {
        Color[] cols = {new Color(90, 140, 220), new Color(230, 190, 150), new Color(200, 120, 90), new Color(120, 180, 120)};
        for (GeoSkeleton.Bone b : sk.bones()) {
            for (GeoSkeleton.Cube c : b.cubes) {
                Vec3 o = c.originPx(), s = c.sizePx();
                int[][] pts = new int[8][];
                for (int k = 0; k < 8; k++) {
                    Vec3 p = new Vec3(o.x() + ((k & 1) != 0 ? s.x() : 0), o.y() + ((k & 2) != 0 ? s.y() : 0), o.z() + ((k & 4) != 0 ? s.z() : 0));
                    pts[k] = proj(pose.transformPoint(b.index(), p), cx, gy, view);
                }
                Color col = b.name.contains("leg") ? cols[0] : b.name.equals("head") ? cols[1] : b.name.contains("arm") ? (b.name.startsWith("right") ? cols[2] : cols[3]) : new Color(170, 170, 180);
                g.setColor(col);
                int[][] edges = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
                for (int[] e : edges) g.drawLine(pts[e[0]][0], pts[e[0]][1], pts[e[1]][0], pts[e[1]][1]);
            }
        }
    }
}

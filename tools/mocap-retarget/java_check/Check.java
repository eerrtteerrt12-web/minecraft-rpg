import com.isekai.combat.shared.motion.*;
import com.isekai.combat.shared.math.*;
import java.io.*;
public class Check {
    public static void main(String[] a) throws Exception {
        GeoSkeleton rig = GeoSkeleton.parse(new FileInputStream(a[0]));
        AnimLibrary lib = AnimLibrary.parse(new FileInputStream(a[1]));
        for (AnimLibrary.Clip c : lib.clips().values()) {
            System.out.printf("CLIP %s len=%.2f ticks active=%.2f..%.2f bones=%d%n", c.name, c.lengthTicks, c.activeStart(), c.activeEnd(), c.bones.size());
            int item = rig.bone("right_item").index();
            Vec3 piv = rig.bone("right_item").pivotPx;
            for (double t = 0; t <= c.lengthTicks + 1e-9; t += 6) {
                RigPose p = RigPose.evaluate(rig, c, t);
                Vec3 h = p.transformPoint(item, piv.add(new Vec3(0, 2.8, 0)));
                Vec3 tip = p.transformPoint(item, piv.add(new Vec3(0, 21.2, 0)));
                System.out.printf("  t=%5.1f hilt=(%.3f,%.3f,%.3f) tip=(%.3f,%.3f,%.3f)%n", t, h.x(), h.y(), h.z(), tip.x(), tip.y(), tip.z());
            }
        }
    }
}

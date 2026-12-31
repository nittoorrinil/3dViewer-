import com.roomscan3d.app.Cloud;
import java.io.*;
public class CloudTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        float[] a=Cloud.unproject(100,100,2,100,100,100,100);check(a[0]==0&&a[1]==0&&a[2]==-2);
        a=Cloud.unproject(150,150,2,100,100,100,100);check(a[0]==1&&a[1]==-1&&a[2]==-2);
        Cloud c=new Cloud();c.add(.001f,.001f,.001f,150);c.add(.002f,.002f,.002f,200);check(c.size()==1&&c.snapshot()[0].confidence()==200);c.add(-.001f,0,0,180);check(c.size()==2);c.add(Float.NaN,0,0,255);check(c.size()==2);
        ByteArrayOutputStream b=new ByteArrayOutputStream();Cloud.writePly(c.snapshot(),b);String s=b.toString("US-ASCII");check(s.contains("element vertex 2")&&s.contains("property uchar confidence")&&s.split("end_header\n")[1].strip().split("\n").length==2);c.clear();check(c.size()==0);System.out.println("PASS: projection, voxel deduplication, negative coordinates, invalid samples, PLY, reset");
    }
}

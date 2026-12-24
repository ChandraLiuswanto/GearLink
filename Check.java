package local.gearlink;
import java.util.Arrays;
public class Check {
 public static void main(String[] args){
 byte[] f=new byte[40]; f[0]=85;f[1]=1;f[3]=1;f[4]=33;f[5]=5;f[6]=(byte)220;
 for(int i=0;i<39;i++)f[39]-=f[i];
 Meter m=new Meter();assert m.feed(Arrays.copyOf(f,20))==-1;
 assert m.feed(Arrays.copyOfRange(f,20,40))==1500;
 assert m.live.size()==21 && m.rows.size()==1;
 byte[] x={85,2,2,62,2,0,100,18,52,1,5,0,0};
 for(int i=0;i<12;i++)x[12]-=x[i];m.feed(x);
 assert m.live.get("Fuel flow").endsWith("3.60 L/h") && m.rows.getLast().contains("0x1234,0x05");
 assert m.record(72,new byte[]{0,0,0,100})==-1 && m.live.get("Odometer").contains("10.0 km");
 f[39]++;assert m.feed(f)==-1;
 System.out.println("Split frame and bad checksum passed");
 }
}
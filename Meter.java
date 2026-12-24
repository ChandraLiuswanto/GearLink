package local.gearlink;
import java.util.*;
class Meter {
    byte[] buf=new byte[0];
    final ArrayDeque<String> rows=new ArrayDeque<>();
    final Map<String,String> live=new LinkedHashMap<>();
    final Map<String,Long> seen=new HashMap<>();
    static final String header="unix_ms,record_id,raw_hex,experimental_readings\n";
    int dropped,frames;
    static int u(byte[] a,int i){return a[i]&255;}
    static int word(byte[] a,int i){return 256*u(a,i)+u(a,i+1);}
    static String hex(byte[] a){
        StringBuilder s=new StringBuilder("0x");String digits="0123456789ABCDEF";
        for(byte b:a)s.append(digits.charAt((b&255)>>4)).append(digits.charAt(b&15));return s.toString();
    }
    int record(int id,byte[] data){
        int[] b=new int[data.length];for(int i=0;i<b.length;i++)b[i]=u(data,i);
        long now=System.currentTimeMillis(); int rpm=-1;
        String fields="";
        if(id==1 && b.length>=33){
            rpm=word(data,0);if(rpm>15000)rpm=-1;
            fields=String.format(Locale.US,"RPM: %s;Speed: %d km/h;Battery: %.2f V;Throttle: %.1f %%;Intake air: %d °C;Temp channel: %d °C;Load: %.1f %%;Intake pressure: %.1f kPa;Ambient pressure: %.1f kPa;Injection: %.1f ms;Ignition: %d °;TPS: %.2f V;O₂: %.2f V;Idle control: %.1f;O₂ correction: %.1f %%;Short trim: %.1f %%;Long trim: %.1f %%;Fuel status: %d;Mode: %d;FI count: %d;FI code: %04X",
                rpm<0?"—":String.valueOf(rpm),b[2],b[6]*18.75/256,b[8]*125./256,b[15]-30,b[14]-30,b[27]*100./255,b[16]*127./256,b[18]*127./256,b[3]*.5,b[4]-30,b[7]*5./256,b[11]*5./256,b[5]*.5,(b[22]-50)*100./256,(b[29]-100)*100./256,(b[30]-100)*100./256,b[26],b[20]-128,b[23],word(data,24));
        }else if(id==0x23e && b.length>=2)fields=String.format(Locale.US,"Fuel flow: %.2f L/h",word(data,0)*.036);
        else if(b.length>=4){
            long n=word(data,0)*65536L+word(data,2);
            if(id==72)fields="Odometer: "+n/10.0+" km";
            if(id==0xf701)fields="Last trip fuel: "+n/100.0+" mL";
            if(id==0xf702)fields="Last trip: "+n/10.0+" km";
        }
        if(!fields.isEmpty())for(String field:fields.split(";")){
            String key=field.split(":")[0];live.put(key,field);seen.put(key,now);
        }
        if(rows.size()==10000){rows.removeFirst();dropped++;}
        rows.add(now+",0x"+Integer.toHexString(id)+","+hex(data)+","+fields+"\n");return rpm;
    }
    boolean start(int x){
        switch(x){case 0x55:case 0x56:case 0x59:case 0x5a:case 0x5b:case 0x60:case 0x61:case 0x62:case 0x6a:case 0x6b:case 0x6c:case 0x6e:case 0xa6:case 0xa9:case 0xaa:return true;default:return false;}
    }
    int feed(byte[] part){
        int n=buf.length;
        if(n+part.length>8192)n=0;
        buf=Arrays.copyOf(buf,n+part.length);System.arraycopy(part,0,buf,n,part.length);
        int latest=-1;
        for(int i=0;i+7<=buf.length;i++){
            int count=u(buf,i+1),p=i+2;
            if(count==0||!start(u(buf,i)))continue;
            int j=0;
            while(j<count && p+3<=buf.length){p+=3+u(buf,p+2);j++;}
            if(j!=count||p+2>buf.length)continue;
            int sum=0;for(int k=i;k<p+2;k++)sum+=buf[k];if((sum&255)!=0)continue;
            frames++;
            for(int k=i+2;k<p;){int end=k+3+u(buf,k+2);int value=record(word(buf,k),Arrays.copyOfRange(buf,k+3,end));if(value>=0)latest=value;k=end;}
            buf=Arrays.copyOfRange(buf,p+2,buf.length);i=-1;
        }
        return latest;
    }
}

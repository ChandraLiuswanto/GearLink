package local.gearlink;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.function.LongSupplier;
class Meter {
    private static final String MISSING = "—";
    static final long FRESH_MS = 2000;

    private enum BikeField {
        HOURS(0xf1a1, "ECU powered hours", 4, b -> String.format(Locale.US, "%.2f h", dword(b, 0) / 3600.0)),
        IGNITIONS(0xf1a2, "Ignition count", 2, b -> Integer.toString(word(b, 0))),
        LAMP_F421(0xf421, "Raw warning-lamp counter", 2, b -> Integer.toString(word(b, 0))),
        LAMP_F44D(0xf44d, "Raw warning-lamp counter", 2, b -> Integer.toString(word(b, 0))),
        DISTANCE(0xff67, "Distance", 70, b -> kilometers(dword(b, 48))),
        ODOMETER(0x0048, "Odometer", 4, b -> kilometers(dword(b, 0))),
        VIN(0xf190, "VIN", 17, Meter::vin),
        MODEL(0xf197, "Model code", 4, Meter::hex),
        SOFTWARE(0xf194, "ECU software ID", 4, Meter::hex),
        HISTOGRAM(0xff62, "Histogram", 70, b -> words(b, 0, 30)),
        COUNTERS(0xff63, "Counters", 70, b -> words(b, 0, 4)),
        START_TEMPS(0xff65, "Start-temperature bins", 70, b -> words(b, 32, 12));

        final int id, length;
        final String label;
        final Function<byte[], String> decode;

        BikeField(int id, String label, int length, Function<byte[], String> decode) {
            this.id = id;
            this.label = label;
            this.length = length;
            this.decode = decode;
        }

        String fields(byte[] data) {
            boolean valid = this == ODOMETER ? data.length >= length : data.length == length;
            return label + ": " + (valid ? decode.apply(data) : MISSING);
        }
    }

    private static final Map<Integer, BikeField> bikeFields = new LinkedHashMap<>();
    static {
        for (BikeField field : BikeField.values()) bikeFields.put(field.id, field);
    }

    private static final class Snapshot {
        final long time;
        final String raw, fields;

        Snapshot(long time, String raw, String fields) {
            this.time = time;
            this.raw = raw;
            this.fields = fields;
        }
    }

    interface Sink {
        void row(long wallMs, long elapsedMs, int id, byte[] data, String csv);
    }

    Sink sink;
    /** Saved throttle calibration of the connected bike; null uses the standard formula b[8]*125/256. */
    ThrottleCal calibration;
    private final LongSupplier wallClock, elapsedClock;

    Meter() {
        this(System::currentTimeMillis, () -> System.nanoTime() / 1_000_000L);
    }

    Meter(LongSupplier wall, LongSupplier elapsed) {
        wallClock = wall;
        elapsedClock = elapsed;
    }

    private final Map<Integer, Snapshot> snapshots = new LinkedHashMap<>();
    byte[] buf=new byte[0];
    final ArrayDeque<String> rows=new ArrayDeque<>();
    final Map<String,String> live=new LinkedHashMap<>();
    final Map<String,Long> seen=new HashMap<>();
    static final String header="unix_ms,record_id,raw_hex,experimental_readings\n";
    int dropped,frames;
    /** Records stored by {@link #feed}; a bike login reply is not a record. */
    int records;
    private int loginReply=-1;
    static int u(byte[] a,int i){return a[i]&255;}
    static int word(byte[] a,int i){return 256*u(a,i)+u(a,i+1);}
    private static long dword(byte[] a, int i) { return word(a, i) * 65536L + word(a, i + 2); }
    private static String kilometers(long tenths) { return (tenths / 10) + "." + (tenths % 10) + " km"; }

    private static String words(byte[] data, int offset, int count) {
        int[] values = new int[count];
        for (int i = 0; i < count; i++) values[i] = word(data, offset + i * 2);
        return Arrays.toString(values);
    }

    private static String vin(byte[] data) {
        for (byte b : data) if (b < 0x20 || b > 0x7e) return MISSING;
        return new String(data, StandardCharsets.US_ASCII);
    }

    static String hex(byte[] a){
        StringBuilder s=new StringBuilder("0x");String digits="0123456789ABCDEF";
        for(byte b:a)s.append(digits.charAt((b&255)>>4)).append(digits.charAt(b&15));return s.toString();
    }
    int record(int id,byte[] data){
        int[] b=new int[data.length];for(int i=0;i<b.length;i++)b[i]=u(data,i);
        long wallMs = wallClock.getAsLong(), elapsedMs = elapsedClock.getAsLong();
        int rpm=-1;
        String fields="";
        if(id==1 && b.length>=33){
            rpm=word(data,0);if(rpm>15000)rpm=-1;
            fields=String.format(Locale.US,"RPM: %s;Speed: %d km/h;Battery: %.2f V;Throttle: %.1f %%;Intake air: %d °C;Temp channel: %d °C;Load: %.1f %%;Intake pressure: %.1f kPa;Ambient pressure: %.1f kPa;Injection: %.1f ms;Ignition: %d °;TPS: %.2f V;O₂: %.2f V;Idle control: %.1f;O₂ correction: %.1f %%;Short trim: %.1f %%;Long trim: %.1f %%;Fuel status: %d;Mode: %d;FI count: %d;FI code: %04X",
                rpm<0?"—":String.valueOf(rpm),b[2],b[6]*18.75/256,throttle(data),b[15]-30,b[14]-30,b[27]*100./255,b[16]*127./256,b[18]*127./256,b[3]*.5,b[4]-30,b[7]*5./256,b[11]*5./256,b[5]*.5,(b[22]-50)*100./256,(b[29]-128)*100./256,(b[30]-128)*100./256,b[26],b[20]-128,b[23],word(data,24));
        }else if(id==0x23e && b.length>=2)fields=String.format(Locale.US,"Fuel flow: %.2f L/h",word(data,0)*.036);
        else if(b.length>=4){
            long n=dword(data,0);
            if(id==72)fields="Odometer: "+n/10.0+" km";
            if(id==0xf701)fields="Last trip fuel: "+n/100.0+" mL";
            if(id==0xf702)fields="Last trip: "+n/10.0+" km";
        }
        if(!fields.isEmpty())for(String field:fields.split(";")){
            String key=field.split(":")[0];live.put(key,field);seen.put(key,elapsedMs);
        }
        String raw = hex(data);
        BikeField field = bikeFields.get(id);
        // Bike Info is a separate projection; export retains its original fields.
        String decoded = field == null ? (fields.isEmpty() ? MISSING : fields) : field.fields(data);
        snapshots.put(id, new Snapshot(wallMs, raw, decoded));
        if(rows.size()==10000){rows.removeFirst();dropped++;}
        String csv = wallMs + ",0x" + Integer.toHexString(id) + "," + raw + "," + fields + "\n";
        rows.add(csv);
        Sink listener = sink;
        if (listener != null) listener.row(wallMs, elapsedMs, id, data.clone(), csv);
        return rpm;
    }

    /** Throttle % of a 0x1 record: calibrated from TPS volts when a calibration is set. */
    double throttle(byte[] data) { return throttle(data, calibration); }

    static double throttle(byte[] data, ThrottleCal cal) {
        if (cal == null) return u(data, 8) * 125. / 256;
        int rpm = word(data, 0);
        return cal.percent(u(data, 7) * 5. / 256, rpm > 15000 ? 0 : rpm);
    }

    /** Feeds one 0x1 record to trip statistics with the decoder's scales; an invalid RPM skips the sample. */
    static void sample(TripStats t, long ms, byte[] d, double throttle, double fuelLh) {
        if (d.length < 33) return;
        int rpm = word(d, 0);
        if (rpm > 15000) return;
        t.sample(ms, u(d, 2), fuelLh, rpm, throttle, u(d, 6) * 18.75 / 256, u(d, 14) - 30, u(d, 15) - 30,
                u(d, 18) * 127. / 256, (u(d, 30) - 128) * 100. / 256, u(d, 26), u(d, 11) * 5. / 256, u(d, 3) * .5);
    }

    String fresh(String key, long now) {
        Long time = seen.get(key);
        String value = live.get(key);
        if (time == null || now < time || now - time >= FRESH_MS || value == null || value.endsWith(": " + MISSING)) {
            return MISSING;
        }
        return value;
    }

    String info() {
        return "Experimental bike information\n" + bikeInfo() + records();
    }

    String bikeInfo() {
        StringBuilder out = new StringBuilder();
        for (BikeField field : bikeFields.values()) {
            appendInfo(out, field.id, snapshots.get(field.id), field.label + ": " + MISSING);
        }
        return out.toString();
    }

    String records() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<Integer, Snapshot> entry : snapshots.entrySet()) {
            if (!bikeFields.containsKey(entry.getKey())) appendInfo(out, entry.getKey(), entry.getValue(), MISSING);
        }
        return out.toString();
    }

    private static void appendInfo(StringBuilder out, int id, Snapshot snapshot, String missing) {
        out.append(String.format(Locale.US, "%04X", id)).append(" · ");
        if (snapshot == null) {
            out.append(missing).append('\n');
        } else {
            out.append(snapshot.fields).append("\nReceived (unix ms): ").append(snapshot.time)
                    .append("\nRaw: ").append(snapshot.raw).append('\n');
        }
    }

    void clearLive() {
        snapshots.clear();
        live.clear();
        seen.clear();
        buf = new byte[0];
        loginReply = -1;
    }

    /** First data byte of the last 0x5A/0x7F01 login reply consumed (0 if empty), or -1; resets to -1. */
    int takeLoginReply() {
        int r = loginReply;
        loginReply = -1;
        return r;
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
            for(int k=i+2;k<p;){
                int len=u(buf,k+2),end=k+3+len,id=word(buf,k);
                if(u(buf,i)==0x5a&&id==0x7f01){loginReply=len>0?u(buf,k+3):0;k=end;continue;}
                records++;
                int value=record(id,Arrays.copyOfRange(buf,k+3,end));if(value>=0)latest=value;k=end;
            }
            buf=Arrays.copyOfRange(buf,p+2,buf.length);i=-1;
        }
        return latest;
    }
}

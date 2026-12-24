package local.gearlink;
import android.app.Activity;
import android.bluetooth.*;
import android.widget.*;
import android.os.Bundle;
import android.view.View;
import java.util.UUID;

public class Main extends Activity {
    BluetoothGatt link;
    TextView status, rpm;
    LinearLayout root, devices;
    Meter meter;
    int packets;
    TextView readings;
    Runnable refresh=new Runnable(){public void run(){
        if(link==null)return;
        StringBuilder s=new StringBuilder();
        for(String key:meter.live.keySet())if(!key.equals("RPM"))s.append(System.currentTimeMillis()-meter.seen.get(key)>3000?key+": —":meter.live.get(key)).append("\n");
        readings.setText(s); readings.postDelayed(this,350);
    }};
    void export(){
        if(meter==null||meter.rows.isEmpty()){status.setText("No complete records yet");return;}
        stop("Capture stopped");
        startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(android.content.Intent.EXTRA_TITLE,"GearLink-"+System.currentTimeMillis()+".csv"),5);
    }
    protected void onActivityResult(int request,int result,android.content.Intent data){
        super.onActivityResult(request,result,data);
        if(request!=5||result!=RESULT_OK||data==null||meter==null)return;
        String[] copy=meter.rows.toArray(new String[0]);
        new Thread(()->{
            try(java.io.Writer out=new java.io.BufferedWriter(new java.io.OutputStreamWriter(getContentResolver().openOutputStream(data.getData()),"UTF-8"))){
                out.write(Meter.header);for(String row:copy)out.write(row);
            }catch(Exception e){runOnUiThread(()->status.setText("Save failed · retry export"));return;}
            runOnUiThread(()->status.setText("Saved "+copy.length+" records"));
        }).start();
    }
    String perm="android.permission.BLUETOOTH_CONNECT";
    Runnable expire=()->rpm.setText("—");
    Runnable timeout=()->stop("Connection timed out. Check ignition and retry.");
    TextView label(String s,int size,int color){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color);
        t.setGravity(17); t.setPadding(0,12,0,12); root.addView(t); return t;
    }
    void button(LinearLayout box,String name,View.OnClickListener action){
        Button b=new Button(this); b.setText(name); b.setAllCaps(false); b.setOnClickListener(action);box.addView(b);
    }
    public void onCreate(Bundle b){
        super.onCreate(b); ScrollView scroll=new ScrollView(this); root=new LinearLayout(this);
        root.setOrientation(1);root.setPadding(42,110,42,110);scroll.setBackgroundColor(0xff07151f);
        scroll.addView(root);setContentView(scroll);
        label("GEARLINK   /   SENSORS",17,0xff79e8d6);
        rpm=label("—",70,-1);label("RPM   ·   experimental",16,0xffbbcfde);
        status=label("Select your paired motorcycle. Test only while parked.",17,-1);
        button(root,"Show paired devices",v->{if(checkSelfPermission(perm)!=0)requestPermissions(new String[]{perm},1);else list();});
        button(root,"Disconnect",v->stop("Disconnected"));
        button(root,"Stop & export CSV",v->export());
        label("Experimental · last 10,000 records per connection",14,0xff79e8d6);
        readings=label("",18,-1);readings.setGravity(17);readings.setLineSpacing(6,1.15f);
        devices=new LinearLayout(this);devices.setOrientation(1);root.addView(devices);
    }
    public void onRequestPermissionsResult(int r,String[] p,int[] g){if(g.length>0&&g[0]==0)list();else status.setText("Nearby devices permission required.");}
    void list(){
        devices.removeAllViews(); BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
        if(a==null||!a.isEnabled()){status.setText("Turn Bluetooth on first.");return;}
        for(BluetoothDevice d:a.getBondedDevices())button(devices,d.getName()+" · "+d.getAddress().substring(12),v->connect(d));
        if(devices.getChildCount()==0)status.setText("No Android-paired devices found.");
    }
    void stop(String s){
        readings.removeCallbacks(refresh);readings.setText("");devices.setVisibility(View.VISIBLE);
        status.removeCallbacks(timeout);rpm.removeCallbacks(expire);rpm.setText("—");status.setText(s);
        BluetoothGatt old=link; link=null;if(old!=null)try{old.close();}catch(SecurityException ignored){}
    }
    protected void onStop(){stop("Disconnected · select bike to retry");super.onStop();}
    void connect(BluetoothDevice bike){
        stop("Connecting…");meter=new Meter(); packets=0;
        link=bike.connectGatt(this,false,events,BluetoothDevice.TRANSPORT_LE);
        if(link==null)stop("Connection unavailable");else {devices.setVisibility(View.GONE);refresh.run();status.postDelayed(timeout,20000);}
    }
    UUID nus(int i){return UUID.fromString("6e40000"+i+"-b5a3-f393-e0a9-e50e24dcca9e");}
    BluetoothGattCallback events=new BluetoothGattCallback(){
        public void onConnectionStateChange(BluetoothGatt g,int code,int state){runOnUiThread(()->{
            if(g!=link)return;
            if(code!=0||state==0)stop("Disconnected · GATT "+code);
            else if(state==2&&!g.discoverServices())stop("Cannot read services");
        });}
        public void onServicesDiscovered(BluetoothGatt g,int code){runOnUiThread(()->{
            if(g!=link)return;
            BluetoothGattService s=g.getService(nus(1));
            BluetoothGattCharacteristic c=s==null?null:s.getCharacteristic(nus(3));
            BluetoothGattDescriptor d=c==null?null:c.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"));
            if(code!=0||d==null){stop("Expected telemetry service not found · GATT "+code);return;}
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if(!g.setCharacteristicNotification(c,true)||!g.writeDescriptor(d))stop("Cannot subscribe");
        });}
        public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int code){runOnUiThread(()->{
            if(g!=link)return;status.removeCallbacks(timeout);
            if(code!=0)stop("Subscription failed · GATT "+code);else status.setText("Listening · waiting for data");
        });}
        public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
            byte[] bytes=c.getValue().clone();runOnUiThread(()->{
                if(g!=link)return;int value=meter.feed(bytes);status.setText("Packets: "+(++packets)+" · Records: "+meter.rows.size()+(meter.dropped>0?" · rolling":""));
                if(value>=0){rpm.setText(String.valueOf(value));rpm.removeCallbacks(expire);rpm.postDelayed(expire,2500);}
            });
        }
    };
}

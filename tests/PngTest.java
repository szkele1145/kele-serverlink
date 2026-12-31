import com.kele.serverlink.ws.*;
import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;
public class PngTest {
 public static void main(String[] args) throws Exception {
  var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  var seen=new CopyOnWriteArrayList<String>();
  mock.createContext("/", ex->{
    String path=ex.getRequestURI().getPath();
    seen.add(ex.getRequestMethod()+" "+path+" "+new String(ex.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
    byte[] reply=(path.contains("broken")?"{}":path.endsWith("/files")?"{\"file_info\":\"mock-info\"}":"{\"id\":\"sent\"}").getBytes();
    ex.sendResponseHeaders(200,reply.length);ex.getResponseBody().write(reply);ex.close();
  });mock.start();try {
    var tm=new QQTokenManager("test","test");
    for(var k:List.of("token","expiresAtMillis")){var f=QQTokenManager.class.getDeclaredField(k);f.setAccessible(true);if(k.equals("token"))f.set(tm,"test-only");else f.setLong(tm,System.currentTimeMillis()+3600000);}
    var pool=new QQReplyPool();pool.add("group","incoming","evt");
    var client=new QQOfficialClient(tm,pool,"http://127.0.0.1:"+mock.getAddress().getPort());
    var buf=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(100,100,2),"png",buf);byte[] png=buf.toByteArray();
    client.sendGroupPng("group",png);assert seen.size()==2;
    assert seen.get(0).startsWith("POST /v2/groups/group/files ");assert seen.get(1).startsWith("POST /v2/groups/group/messages ");
    var up=JsonParser.parseString(seen.get(0).split(" ",3)[2]).getAsJsonObject();
    assert up.get("file_type").getAsInt()==1 && !up.get("srv_send_msg").getAsBoolean() && up.get("file_name").getAsString().endsWith(".png");
    assert Arrays.equals(png,Base64.getDecoder().decode(up.get("file_data").getAsString()));
    var msg=JsonParser.parseString(seen.get(1).split(" ",3)[2]).getAsJsonObject();assert msg.get("msg_type").getAsInt()==7 && msg.getAsJsonObject("media").get("file_info").getAsString().equals("mock-info");
    assert msg.get("msg_id").getAsString().equals("incoming") && msg.has("msg_seq");
    try{client.sendGroupPng("broken",png);throw new AssertionError();}catch(IllegalStateException expected){}assert seen.size()==3;
    try{client.sendGroupPng("group",new byte[5*1024*1024+1]);throw new AssertionError();}catch(IllegalArgumentException expected){}assert seen.size()==3;
    System.out.println("PASS QQ PNG upload, reply, missing file_info, oversize");
  }finally{mock.stop(0);}
 }
}
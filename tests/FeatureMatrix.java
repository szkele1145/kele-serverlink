import com.kele.serverlink.system.*;
import com.kele.serverlink.command.CommandSystem.Context;
import com.kele.serverlink.config.YamlConfig;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.io.*;
import javax.imageio.ImageIO;
import java.net.*;
import java.net.http.HttpClient;
import com.sun.net.httpserver.HttpServer;

public class FeatureMatrix {
 static int failures;
 static void check(boolean ok,String label){System.out.println((ok?"PASS ":"FAIL ")+label);if(!ok) failures++;}
 static void image(OnlineReport.Result r,String label) throws Exception {check(r.png()!=null && ImageIO.read(new ByteArrayInputStream(r.png()))!=null,label);}
 public static void main(String[] args) throws Exception {
  Path root=Files.createTempDirectory("kele-matrix-");Path file=root.resolve("config.yml");
  YamlConfig cfg=new YamlConfig(file);cfg.load();String original=Files.readString(file);
  check(cfg.getBoolean("system.online_report.enable",false),"fresh defaults");
  Files.writeString(file,"system:\n  online_report:\n    name: 'Matrix Test'\n    enable: false\n");cfg.load();
  check("Matrix Test".equals(cfg.getString("system.online_report.name",""))&&!cfg.getBoolean("system.online_report.enable",true),"migration values");
  check(cfg.contains("system.community.approval"),"migration new fields");
  String migrated=Files.readString(file);cfg.load();check(migrated.equals(Files.readString(file)),"idempotent migration");
  Path alt=root.resolve("other.yml");Files.writeString(alt,"custom:\n  note: 'my data'\n");YamlConfig other=new YamlConfig(alt);other.load();check("my data".equals(other.getString("custom.note","")),"unknown key preserved");
  cfg.set("system.community.staff_session","QQ:200");cfg.set("system.community.approval",true);cfg.set("system.community.server_id","alpha");cfg.set("system.community.shared_dir",root.resolve("share").toString());
  var sent=new ArrayList<String>();Path requests=root.resolve("requests");var service=new Community(cfg,requests,(sid,text)->sent.add(sid+" "+text));
  var player=new Context("QQ",true,"100","321","Steve",false);var otherUser=new Context("QQ",true,"100","322","Alex",false);var staff=new Context("QQ",true,"200","42","Staff",true);var wrong=new Context("QQ",true,"201","42","Staff",true);
  int[] calls={0};Community.Approval approve=(id,name)->{calls[0]++;return id.equals("321")&&name.equals("Steve");};
  String applied=service.command(player,"申请","Steve building",approve);check(sent.size()==1&&sent.get(0).startsWith("QQ:200 "),"application staff routing");
  String id=applied.substring(applied.length()-11);service.command(player,"申请","Steve again",approve);check(sent.size()==1,"duplicate application blocked");
  service.command(wrong,"通过",id,approve);service.command(otherUser,"通过",id,approve);check(calls[0]==0,"wrong group and non-admin blocked");
  service=new Community(cfg,requests,(sid,text)->sent.add(sid+" "+text));service.command(staff,"通过",id,approve);service.command(staff,"通过",id,approve);check(calls[0]==1&&sent.get(sent.size()-1).startsWith("QQ:100 "),"reload + approval once + source routing");
  var actor=new Context("Game",true,"abc","abc","Steve",false);String ticket=service.command(actor,"举报","private-detail",approve);String tid=ticket.substring(ticket.length()-11);
  check(!service.command(otherUser,"工单",tid,approve).contains("private-detail"),"ticket isolated");service.command(staff,"回复",tid+" resolved",approve);check(service.command(actor,"工单",tid,approve).contains("resolved")&&sent.get(sent.size()-1).startsWith("Game:abc "),"game ticket response");
  var betaCfg=new YamlConfig(root.resolve("beta.yml"));betaCfg.load();betaCfg.set("system.community.shared_dir",root.resolve("share").toString());betaCfg.set("system.community.server_id","beta");var beta=new Community(betaCfg,root.resolve("beta"),(x,y)->{});
  List<String> lines=new ArrayList<>();service.tick(3,lines::add);beta.tick(4,lines::add);service.chat("Steve","你好");beta.tick(4,lines::add);beta.tick(4,lines::add);service.tick(3,lines::add);check(lines.size()==1&&lines.get(0).contains("你好"),"two instances unicode no echo/repeat");check(service.command(player,"全服状态","",approve).contains("beta · 4"),"peer heartbeat");
  var folder=root.resolve("online");var report=new OnlineReport(folder,Clock.systemDefaultZone());var cards=new ServerCards(folder,report);long now=System.currentTimeMillis();var uuid=UUID.randomUUID().toString();report.sample(now-600000,List.of(uuid));report.lifecycle(false,now-450000);report.lifecycle(true,now-60000);report.sample(now-500,List.of());var chart=report.render("6h","Matrix",true,false,"#");image(chart,"online PNG");check(chart.caption().contains("关服"),"shutdown");check(ServerCards.diagnose()==null,"font and PNG diagnostic");
  var monday=LocalDate.now().with(DayOfWeek.MONDAY);long t=monday.minusDays(3).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();report.sample(t-604800000,List.of(uuid));report.sample(t,List.of(uuid,UUID.randomUUID().toString()));cards.visit("Steve",t);cards=new ServerCards(folder,report);var week=cards.week(monday,"Test",true,true);image(week,"weekly PNG");check(week.caption().contains("+100.0%"),"week over week");
  image(cards.profile("Steve",7260,3,15,true,false,true),"profile after restart");cards.sample(now-500,19.7,50.75,1024);image(cards.performance("6h","Test",false,true),"performance");image(ServerCards.card("Test",List.of("20 TPS"),true,null),"status");
  var http=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);var payloads=new ArrayList<String>();http.createContext("/",exchange->{payloads.add(new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1));byte[] response="{\"ok\":true}".getBytes();exchange.sendResponseHeaders(exchange.getRequestURI().getPath().equals("/deny")?403:200,response.length);exchange.getResponseBody().write(response);exchange.close();});http.start();
  try {String url="http://127.0.0.1:"+http.getAddress().getPort();var client=HttpClient.newHttpClient();check(ChartUpload.send(client,url,"-100",null,chart.png())&&payloads.get(0).contains("name=\"photo\""),"Telegram multipart loopback");check(ChartUpload.send(client,url,"123","dummy",chart.png())&&payloads.get(1).contains("files[0]"),"Discord multipart loopback");check(!ChartUpload.send(client,url+"/deny","123","dummy",chart.png()),"403 returns failure");}finally{http.stop(0);}
  if(failures>0)throw new AssertionError(failures+" failures");
 }
}

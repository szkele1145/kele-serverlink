import com.kele.serverlink.system.Community;
import com.kele.serverlink.command.CommandSystem.Context;
import com.kele.serverlink.config.YamlConfig;
import java.nio.file.*;
import java.util.*;
public class Boundary {
 public static void main(String[] argv)throws Exception {
  var root=Files.createTempDirectory("edge");var cfg=new YamlConfig(root.resolve("config.yml"));cfg.load();cfg.set("system.community.staff_session","QQ:200");
  var staff=new Context("QQ",true,"200","10","Staff",true);var player=new Context("Game",true,"abc","abc","Nova",false);
  var notes=new ArrayList<String>();var box=new Community(cfg,root,(sid,msg)->notes.add(sid+msg));Files.writeString(root.resolve("abcdef00000.properties"),"body="+(char)92+"uZZZZ");
  String accepted=box.command(player,"反馈","test",null);assert accepted.startsWith("已登记"):accepted;String id=accepted.substring(accepted.length()-11);String list=box.command(staff,"工单","列表",null);assert list.contains(id)&&list.contains("异常记录"):list;
  for(String action:List.of("回复","结单")){
   int count=notes.size();assert box.command(staff,action,id+" "+"字".repeat(301),null).contains("过长");assert notes.size()==count;
   assert box.command(staff,action,id+" "+"字".repeat(300),null).contains("已处理");assert notes.size()==count+1;
   box=new Community(cfg,root,(sid,msg)->notes.add(sid+msg));
  }
  String text=box.command(player,"工单",id,null);assert text.contains("已结单")&&text.contains("回复："+"字".repeat(300))&&text.contains("结单说明："+"字".repeat(300));
  System.out.println("PASS malformed-record isolation, 300/301 reply & close, notification count, restart persistence");
 }
}

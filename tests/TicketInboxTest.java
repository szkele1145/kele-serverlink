import com.kele.serverlink.system.Community;
import com.kele.serverlink.command.CommandSystem.Context;
import com.kele.serverlink.config.YamlConfig;
import java.nio.file.*;
import java.util.*;
public class TicketInboxTest {
 public static void main(String[] args)throws Exception {
  Path dir=Files.createTempDirectory("inbox");var cfg=new YamlConfig(dir.resolve("config.yml"));cfg.load();cfg.set("system.community.staff_session","QQ:200");
  var staff=new Context("QQ",true,"200","10","Staff",true);var user=new Context("QQ",true,"200","11","Guest",false);var wrong=new Context("QQ",true,"201","10","Staff",true);
  var game=new Context("Game",true,"abc","abc","Nova",false);var notes=new ArrayList<String>();var c=new Community(cfg,dir,(sid,msg)->notes.add(sid+msg));
  assert c.command(staff,"工单","",null).contains("0 条");
  String result=c.command(game,"举报","private-test",null);String id=result.substring(result.length()-11);assert notes.get(0).startsWith("QQ:200");
  for(int i=0;i<5;i++)c.command(user,"反馈","test"+i,null);
  String page=c.command(staff,"工单","列表",null);assert page.contains("6 条")&&page.contains("下一页")&&!page.contains("private-test");
  assert c.command(staff,"工单","待处理 2",null).contains("2/2");assert c.command(staff,"工单","列表 3",null).contains("超出");
  for(var ctx:List.of(user,wrong,game))assert !c.command(ctx,"工单","全部",null).contains("6 条");
  assert !c.command(wrong,"工单",id,null).contains("private-test");assert c.command(staff,"工单",id,null).contains("Nova");
  c.command(staff,"回复",id+" investigating",null);assert c.command(staff,"工单","已回复",null).contains(id);
  c.command(staff,"结单",id+" finished",null);String detail=c.command(game,"工单",id,null);assert detail.contains("investigating")&&detail.contains("finished")&&detail.contains("已结单");
  assert c.command(staff,"结单",id,null).contains("已处理");assert c.command(staff,"工单","已结单",null).contains(id);
  System.out.println("PASS ticket inbox / paging / access control / reply-close / retained answers");
 }
}

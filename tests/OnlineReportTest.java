import com.kele.serverlink.system.OnlineReport;
import java.nio.file.*;
import java.time.*;
import java.util.*;
public class OnlineReportTest {
 public static void main(String[] args) throws Exception {
  Path dir=Files.createTempDirectory("kele-report");
  Clock clock=Clock.fixed(Instant.parse("2026-01-01T04:00:00Z"),ZoneId.of("Asia/Shanghai"));
  var report=new OnlineReport(dir,clock);
  assert report.render("今天","Test",false,false,"#").png()==null;
  for(int i=0;i<1440;i++) {
   if(i>610 && i<750) continue;
   var ids=new ArrayList<String>();
   for(int j=0;j<12+Math.round(10*Math.sin(i/80.0))+i%3;j++) ids.add(new UUID(0,j).toString());
   report.sample(clock.millis()-(1439-i)*60000L,ids);
  }
  report.lifecycle(false,clock.millis()-(1439-611)*60000L);
  report=new OnlineReport(dir,clock);
  report.lifecycle(true,clock.millis()-(1439-750)*60000L);
  assert report.render("24h","测试",true,false,"#").caption().contains("关服");
  var result=report.render("12-31 01-01","Kele Survival",true,false,"#");
  System.out.println(result.caption());
  assert result.caption().contains("24") && result.png().length>10000;
  Files.write(Path.of("online-preview.png"),report.render("24h","可乐生存服",true,false,"#").png()); System.out.println(dir.resolve("demo.png"));
  for(String s:List.of("今天","昨天","7d","30d","6h","2025-12-31 2026-01-01","")) assert report.render(s,"Test",false,true,"#").png()!=null;
  for(String s:List.of("0h","91d","02-30","2026-02-01")) assert report.render(s,"Test",true,false,"#").png()==null;
 }
}

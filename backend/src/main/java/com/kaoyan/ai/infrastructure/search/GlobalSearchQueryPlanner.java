package com.kaoyan.ai.infrastructure.search;

import com.kaoyan.ai.converter.search.GlobalSearchConverter;
import com.kaoyan.ai.converter.search.SearchVocabulary;
import com.kaoyan.ai.repository.search.GlobalSearchSource;
import java.util.*;
import org.springframework.stereotype.Component;

/** 用真实学校名称和受控简称识别业务边界，不让 CJK 产生“学建”“大计”等跨边界必需词。 */
@Component
public class GlobalSearchQueryPlanner {
  private final GlobalSearchSource source;
  public GlobalSearchQueryPlanner(GlobalSearchSource source) { this.source=source; }
  public record Plan(String text,List<String> schoolIds) {
    public Plan {schoolIds=List.copyOf(schoolIds);}
    public String schoolId() {return schoolIds.size()==1?schoolIds.get(0):null;}
  }


//
  /*根据真实学校名称和已有简称识别词语边界。负责预处理关键词：识别学校名称、简称和词语边界。
  例如，把‘清华大学建筑’处理成‘清华大学＋建筑’，
  防止 CJK 分词产生没有业务意义的‘学建’，导致搜不到结果*/
  public Plan plan(String keyword) { return plan(keyword,source.schoolNames()); }

  public static Plan plan(String keyword,Collection<String> schoolNames) {
    var names=new TreeSet<String>();
    schoolNames.stream().filter(name->name!=null && !name.isBlank()).forEach(names::add);
    // 已有受控校名简称在独立网关/测试中同样可用；专业别名不当作学校。
    SearchVocabulary.aliases().keySet().stream().filter(name->name.endsWith("大学")).forEach(names::add);
    var candidates=new HashMap<String,String>();
    names.stream().filter(name->name!=null && !name.isBlank()).forEach(name->candidates.put(name,name));
    SearchVocabulary.aliases().forEach((name,alias)->{if(names.contains(name)) candidates.putIfAbsent(alias,name);});
    var match=candidates.entrySet().stream().filter(entry->keyword.contains(entry.getKey()))
        .sorted(Comparator.<Map.Entry<String,String>>comparingInt(entry->entry.getKey().length()).reversed()
            .thenComparing(Map.Entry::getKey)).findFirst();
    if(match.isEmpty()) return partial(keyword,names);
    String word=match.get().getKey(),name=match.get().getValue();
    int offset=keyword.indexOf(word);
    String text=String.join(" ",keyword.substring(0,offset).strip(),name,
        keyword.substring(offset+word.length()).strip()).strip().replaceAll("\\s+"," ");
    return new Plan(text,List.of(GlobalSearchConverter.schoolId(name)));
  }

  /** 省略校名保留歧义：西南→所有以西南开头的学校，不擅自扩展成西南大学。 */
  private static Plan partial(String keyword,Set<String> names) {
    String best="";int bestOffset=-1;
    for(int offset=0;offset<keyword.length()-1;offset++) {
      for(String name:names) {
        int length=0;
        while(offset+length<keyword.length() && length<name.length()
            && keyword.charAt(offset+length)==name.charAt(length)) length++;
        if(length<2 || length<=best.length()) continue;
        String prefix=keyword.substring(offset,offset+length);
        if(!prefix.codePoints().allMatch(c->Character.UnicodeScript.of(c)==Character.UnicodeScript.HAN)) continue;
        String remainder=(keyword.substring(0,offset)+keyword.substring(offset+length)).replaceAll("\\s+","");
        if(remainder.length()<2) continue;
        best=prefix;bestOffset=offset;
      }
    }
    if(bestOffset<0) return new Plan(keyword,List.of());
    String prefix=best;
    var ids=names.stream().filter(name->name.startsWith(prefix)).map(GlobalSearchConverter::schoolId).toList();
    String text=String.join(" ",keyword.substring(0,bestOffset).strip(),prefix,
        keyword.substring(bestOffset+prefix.length()).strip()).strip().replaceAll("\\s+"," ");
    return new Plan(text,ids);
  }
}

package etherial.injector.mixin;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.util.*;
public final class MixinConfigReader {
    private static final ObjectMapper JSON=new ObjectMapper();
    public record Config(String name,String packageName,List<String> mixins,List<String> client,List<String> server){}
    public Config read(InputStream input,String name)throws IOException{JsonNode n=JSON.readTree(input);return new Config(name,n.path("package").asText(""),strings(n.path("mixins")),strings(n.path("client")),strings(n.path("server")));}
    private static List<String> strings(JsonNode n){if(!n.isArray())return List.of();List<String> r=new ArrayList<>();n.forEach(x->r.add(x.asText()));return List.copyOf(r);}
}

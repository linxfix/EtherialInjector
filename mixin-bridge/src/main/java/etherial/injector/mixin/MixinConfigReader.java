package etherial.injector.mixin;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.util.*;
public final class MixinConfigReader {
    private static final ObjectMapper JSON=new ObjectMapper();
    public record Config(String name,String packageName,List<String> mixins,List<String> client,List<String> server){}
    public Config read(InputStream input,String name)throws IOException{
        JsonNode n=JSON.readTree(input);
        if(n==null || !n.isObject())throw new IOException("Mixin config must contain a JSON object: " + name);
        if(n.has("package") && !n.get("package").isTextual())throw new IOException("Mixin package must be a string");
        return new Config(name,n.path("package").asText(""),strings(n.path("mixins")),strings(n.path("client")),strings(n.path("server")));
    }
    private static List<String> strings(JsonNode n)throws IOException{
        if(n.isMissingNode())return List.of();
        if(!n.isArray())throw new IOException("Mixin class lists must be arrays");
        List<String> r=new ArrayList<>();
        for(JsonNode value:n){if(!value.isTextual() || value.asText().isBlank())throw new IOException("Mixin class names must be non-blank strings");r.add(value.asText());}
        return List.copyOf(r);
    }
}

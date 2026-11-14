package etherial.injector.mixin;
import java.util.*;
public final class MixinCompatibilityAnalyzer {
    private static final List<String> FAMILIES=List.of("@Inject","@Redirect","@ModifyArg","@ModifyArgs","@ModifyVariable","@ModifyConstant","@Accessor","@Invoker","Mixin Extras");
    public MixinDiagnostics analyze(MixinConfigReader.Config c,Set<String> loaded){List<String> targets=new ArrayList<>();for(String m:concat(c.mixins(),c.client(),c.server()))targets.add(c.packageName()+"."+m);List<String> unsupported=targets.stream().map(t->t+": standard Mixin cannot be safely applied dynamically to an already running JVM").toList();return new MixinDiagnostics(c.name(),targets,List.of(),unsupported,List.of("Diagnostic only: annotation families inspected conceptually: "+String.join(", ",FAMILIES),"Use Module API or configure Mixin during application startup."));}
    private List<String> concat(List<String>... a){return Arrays.stream(a).flatMap(Collection::stream).toList();}
}

package etherial.injector.mixin;
import java.util.List;
public record MixinDiagnostics(String config,List<String> targets,List<String> supported,List<String> unsupported,List<String> notes){public MixinDiagnostics{targets=List.copyOf(targets);supported=List.copyOf(supported);unsupported=List.copyOf(unsupported);notes=List.copyOf(notes);}}

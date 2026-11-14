package etherial.injector.bootstrap;
public final class JVMValidator {
    public record Result(boolean valid,String javaVersion,String message) {}
    public Result validate(ProcessDiscovery.ProcessInfo p){String n=p.displayName();if(!n.toLowerCase().contains("java"))return new Result(false,"unknown","Process does not look like a Java process");return new Result(true,"unconfirmed","Target Java version is only confirmed after agent-side inspection.");}
}

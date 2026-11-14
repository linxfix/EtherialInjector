package etherial.injector.api;
public interface EtherialModule {
    void onLoad(ModuleContext context) throws Exception;
    void onEnable() throws Exception;
    void onDisable() throws Exception;
}

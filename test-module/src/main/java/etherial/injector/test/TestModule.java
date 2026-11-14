package etherial.injector.test;
import etherial.injector.api.*;
public final class TestModule implements EtherialModule {
    private ModuleContext context;
    public void onLoad(ModuleContext context){this.context=context;context.log("Test module loaded");}
    public void onEnable(){context.log("Test module enabled");}
    public void onDisable(){context.log("Test module disabled");}
}

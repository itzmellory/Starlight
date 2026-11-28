package starlight.ui;
import arc.scene.ui.layout.Table;
import mindustry.gen.Tex;
public final class EditorUiTheme{
    private EditorUiTheme(){}
    public static void apply(Table table){
        table.background(Tex.pane);
        table.margin(8f);
        table.defaults().pad(3f);
    }
    public static void section(Table table, String title){
        table.table(Tex.button, panel -> {
            panel.margin(7f);
            panel.add(title).color(mindustry.graphics.Pal.accent).left().row();
        }).growX().padBottom(5f).row();
    }
}

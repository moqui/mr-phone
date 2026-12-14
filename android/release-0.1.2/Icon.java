import com.android.aapt.Resources.ResourceTable;
import java.io.FileOutputStream;
import java.util.zip.ZipFile;

// Preserve the optimized table's IDs, including references from compiled code.
class Icon {
    static ResourceTable read(String path) throws Exception {
        try (var zip = new ZipFile(path)) {
            return ResourceTable.parseFrom(zip.getInputStream(zip.getEntry("resources.pb")));
        }
    }

    public static void main(String[] args) throws Exception {
        var table = read(args[0]).toBuilder();
        var app = table.getPackageBuilder(0);
        var update = read(args[1]).getPackage(0);
        for (var type : app.getTypeBuilderList()) {
            String name = type.getName();
            if (!name.equals("mipmap") && !name.equals("drawable")) continue;
            var add = update.getTypeList().stream()
                .filter(t -> t.getName().equals(name)).findFirst().orElseThrow();
            if (!add.getTypeId().equals(type.getTypeId())) throw new Exception("Type mismatch");
            if (name.equals("mipmap")) {
                if (type.getEntryCount() != 1 || !type.getEntry(0).getName().equals("ic_launcher"))
                    throw new Exception("Unexpected mipmaps");
                type.clearEntry().addAllEntry(add.getEntryList());
            } else {
                var bg = add.getEntryList().stream()
                    .filter(e -> e.getName().equals("phone_velvet")).findFirst().orElseThrow();
                if (type.getEntryList().stream().anyMatch(e -> e.getEntryId().equals(bg.getEntryId())))
                    throw new Exception("Drawable ID collision");
                type.addEntry(bg);
            }
        }
        try (var output = new FileOutputStream(args[2])) {
            table.build().writeTo(output);
        }
    }
}

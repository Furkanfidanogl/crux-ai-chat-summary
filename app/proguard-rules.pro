# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Keep useful production crash traces while allowing class/member obfuscation.
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*,InnerClasses,EnclosingMethod

# If you keep the line number information, uncomment this to
# hide the original source file name.
-renamesourcefileattribute SourceFile

# Firestore reflection models. @Keep already protects them; these rules make the contract explicit.
-keep class com.furkanfidanoglu.cruxaisummarize.data.model.** {
    public <init>();
    public <fields>;
    public <methods>;
}

# Log4j API instantiates default message factories reflectively when POI initializes.
-keep class org.apache.logging.log4j.message.**Factory { public <init>(); }
-keep class org.apache.logging.log4j.simple.SimpleLoggerContextFactory { public <init>(); }

# Commons Compress builds ZIP extra fields with getDeclaredConstructor().
-keep class * implements org.apache.commons.compress.archivers.zip.ZipExtraField { public <init>(); }
-keepclassmembers class * extends org.apache.poi.ooxml.POIXMLDocumentPart { public <init>(...); }

# XMLBeans relies on generated schema classes and reflection. R8 can safely remove the
# unused Apache POI desktop/AWT modules while retaining the DOCX/XLSX call graph.
-keep class org.apache.xmlbeans.** { *; }
-keep class * extends org.apache.xmlbeans.StringEnumAbstractBase { *; }
# XMLBeans resolves these names from its compiled .xsb schema metadata.
-keep class org.apache.poi.schemas.ooxml.system.** { *; }
-keep interface org.openxmlformats.schemas.** { public static ** type; public static ** Factory; }
-keep class org.openxmlformats.schemas.**.impl.** { public <init>(org.apache.xmlbeans.SchemaType); }
-keep interface com.microsoft.schemas.** { public static ** type; public static ** Factory; }
-keep class com.microsoft.schemas.**.impl.** { public <init>(org.apache.xmlbeans.SchemaType); }
-keep class org.apache.poi.xssf.usermodel.XSSFWorkbookFactory { *; }
-keep class org.apache.poi.hssf.usermodel.HSSFWorkbookFactory { *; }
-dontwarn javax.xml.stream.**
-dontwarn org.apache.xmlbeans.**

# Apache POI's optional desktop/SVG integrations are not used on Android.
-dontwarn java.awt.**
-dontwarn org.apache.batik.**
-dontwarn org.osgi.framework.**

# Build-time annotations on the logging API used by the Office reader.
-dontwarn aQute.bnd.annotation.baseline.BaselineIgnore
-dontwarn aQute.bnd.annotation.spi.ServiceConsumer
-dontwarn aQute.bnd.annotation.spi.ServiceProvider
-dontwarn edu.umd.cs.findbugs.annotations.Nullable
-dontwarn edu.umd.cs.findbugs.annotations.SuppressFBWarnings

# Commons Compress has optional XZ/Zstd branches. DocumentText checks for
# binary XLS or STORED/DEFLATED OOXML entries before invoking POI.
-dontwarn com.github.luben.zstd.ZstdInputStream
-dontwarn org.tukaani.xz.MemoryLimitException
-dontwarn org.tukaani.xz.SingleXZInputStream
-dontwarn org.tukaani.xz.XZInputStream

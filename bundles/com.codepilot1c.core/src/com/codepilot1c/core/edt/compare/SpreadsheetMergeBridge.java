// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.compare;

import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com._1c.g5.v8.dt.compare.core.*;
import com._1c.g5.v8.dt.compare.model.*;
import com._1c.g5.v8.dt.compare.merge.*;
import org.eclipse.core.runtime.*;

/** Guarded adapter for EDT compare 28/29: same participant indexes preserve native EClass caches.
 * All unrelated behavior is delegated. Actual writes are native postponed operations.
 */
public final class SpreadsheetMergeBridge {
    private static final Map<IComparisonSession,Map<Long,Saved>> SAVED=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<IComparisonSession,Set<Long>> DIRTY=Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<IComparisonParticipant,IComparisonParticipant> WRAPPED=new IdentityHashMap<>();
    private static List<IComparisonParticipant> participants;
    private static final String SOLID_PARTICIPANT =
            "com._1c.g5.v8.dt.internal.compare.SolidResourceComparisonParticipant";
    record Saved(String resultHash,Map<String,String> sides) {}
    private SpreadsheetMergeBridge() {}

    // The proxy dispatches by method name and argument position. Check the actual SDK
    // before installing any proxies, including overloads that would enter the same branch.
    static void verifyContract(int major, Class<?> participant) {
        if (major == 28) return; // Keep the existing SDK 28 adapter.
        if (major != 29) throw new IllegalStateException("Unsupported compare SDK major " + major);
        requireCallback(participant, "supportsCustomMerging", boolean.class, ComparisonNode.class, IComparisonSession.class);
        requireCallback(participant, "validateMerge", void.class,
                IMergeSession.class, ComparisonContext.class, ComparisonNode.class, List.class);
        requireCallback(participant, "merge", IStatus.class,
                TopComparisonNode.class, MergeContext.class, IProgressMonitor.class);
        for (String name : List.of("saveCustomSettings", "restoreCustomSettings")) {
            requireCallback(participant, name, void.class,
                    ComparisonNode.class, SerializableMergeSettings.class, IComparisonSession.class);
        }
    }

    private static void requireCallback(Class<?> type, String name, Class<?> result, Class<?>... parameters) {
        var matches = Arrays.stream(type.getMethods()).filter(m -> m.getName().equals(name)).toList();
        if (matches.size() != 1 || matches.get(0).getReturnType() != result
                || Modifier.isStatic(matches.get(0).getModifiers())
                || !Arrays.equals(matches.get(0).getParameterTypes(), parameters)) {
            throw new IllegalStateException("Incompatible compare participant callback: " + name);
        }
    }

    public static synchronized void install() {
        if(participants!=null)return;
        try {
            var bundle=Platform.getBundle("com._1c.g5.v8.dt.compare");
            if(bundle==null)throw new IllegalStateException("EDT compare bundle unavailable");
            verifyContract(bundle.getVersion().getMajor(), IComparisonParticipant.class);
            var manager=EdtComparisonService.manager();
            if(manager.hasActiveComparison())throw new IllegalStateException("Wait for active comparison to finish");
            if(!manager.getClass().getName().equals("com._1c.g5.v8.dt.internal.compare.ComparisonManager"))throw new IllegalStateException("Unknown comparison manager");
            var field=manager.getClass().getDeclaredField("participants");
            if (Modifier.isStatic(field.getModifiers()) || !List.class.isAssignableFrom(field.getType()))
                throw new IllegalStateException("Unknown comparison participant storage");
            field.setAccessible(true);
            @SuppressWarnings("unchecked") var list=(List<IComparisonParticipant>)field.get(manager);
            if(list.stream().noneMatch(p->p.getClass().getName().equals(SOLID_PARTICIPANT)))throw new IllegalStateException("Native resource participant missing");
            var replacements=new ArrayList<IComparisonParticipant>();
            for(var original:list) {
                var wrapper=(IComparisonParticipant)Proxy.newProxyInstance(original.getClass().getClassLoader(),participantInterfaces(original),(proxy,method,args)->dispatch(original,method,args));
                replacements.add(wrapper);WRAPPED.put(wrapper,original);
            }
            if(manager.hasActiveComparison())throw new IllegalStateException("Wait for active comparison to finish");
            replaceParticipants(list, replacements);
            participants=list;
        }catch(ReflectiveOperationException|RuntimeException e){WRAPPED.clear();throw new IllegalStateException("Spreadsheet merge integration unavailable: "+e,e);}
    }

    static <T> void replaceParticipants(List<T> target, List<T> replacements) {
        if (target.size() != replacements.size()) throw new IllegalStateException("Compare participant count changed");
        var previous = List.copyOf(target);
        int changed = 0;
        try {
            for (; changed < previous.size(); changed++) target.set(changed, replacements.get(changed));
        } catch (RuntimeException error) {
            // Restore every replaced slot if the manager refused one of the later writes.
            while (changed > 0) {
                changed--;
                try { target.set(changed, previous.get(changed)); }
                catch (RuntimeException rollback) { error.addSuppressed(rollback); }
            }
            throw error;
        }
    }
    public static synchronized void shutdown() {
        if(participants!=null)for(int i=0;i<participants.size();i++){var original=WRAPPED.get(participants.get(i));if(original!=null)participants.set(i,original);}
        participants=null;WRAPPED.clear();SAVED.clear();DIRTY.clear();SpreadsheetMergeSemantics.clear();
    }
    public static boolean supports(ComparisonNode node) {
        if(!(node instanceof SolidResourceComparisonNode n))return false;
        return "SpreadsheetDocument".equals(n.getMainQualifyingType()) && "SpreadsheetDocument".equals(n.getOtherQualifyingType())
            && n.getMainSymlink()!=null && n.getOtherSymlink()!=null;
    }
    public static void dirty(IComparisonSession session,long id,boolean value) {
        synchronized(DIRTY){var ids=DIRTY.computeIfAbsent(session,s->new HashSet<>());if(value)ids.add(id);else ids.remove(id);if(ids.isEmpty())DIRTY.remove(session);}
    }
    public static boolean dirty(IComparisonSession session){synchronized(DIRTY){return DIRTY.containsKey(session);}}
    public static Map<String,String> fingerprints(IComparisonSession session,SolidResourceComparisonNode node) {
        var result=new TreeMap<String,String>();
        for(var side:ComparisonSide.values())if(side!=ComparisonSide.COMMON_ANCESTOR || session.isThreeWay()) {
            result.put(side.name(),EdtComparisonService.hash(read(session,node,side)));
            if(node.getSymlink(side)==null)continue;
            var dt=session.getDataSource(side).getDtProject();var project=dt==null?null:dt.getWorkspaceProject();
            if(project==null || project.getLocation()==null)throw new IllegalStateException("Guarded spreadsheet merge requires local workspace projects");
            var relative=ComparisonUtils.getFilePathBySymlink(node.getSymlink(side),node.getQualifyingType(side),EdtComparisonService.converter());
            try {
                var root=project.getLocation().toFile().toPath().toRealPath();var file=root.resolve(relative).normalize();
                if(!java.nio.file.Files.isRegularFile(file))file=root.resolve("src").resolve(relative).normalize();
                file=file.toRealPath();if(!file.startsWith(root))throw new IllegalStateException("Linked spreadsheet outside project is unsupported");
                try(var stream=java.nio.file.Files.newInputStream(file)){
                    byte[] bytes=stream.readNBytes(SpreadsheetMergeCodec.MAX_BYTES+1);if(bytes.length>SpreadsheetMergeCodec.MAX_BYTES)throw new IllegalArgumentException("Spreadsheet exceeds 2 MiB");
                    result.put(side.name()+"_live",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
                }
            }catch(java.io.IOException|java.security.NoSuchAlgorithmException e){throw new IllegalStateException("Cannot verify live spreadsheet source",e);}
        }
        return result;
    }
    public static String read(IComparisonSession session,SolidResourceComparisonNode node,ComparisonSide side) {
        String link=node.getSymlink(side);String type=node.getQualifyingType(side);
        if(link==null || !"SpreadsheetDocument".equals(type))return null;
        var path=ComparisonUtils.getFilePathBySymlink(link,type,EdtComparisonService.converter());
        var source=session.getDataSource(side);if(!source.fileExists(path))return null;
        try(var in=source.getFileStream(path)) {
            byte[] bytes=in.readNBytes(SpreadsheetMergeCodec.MAX_BYTES+1);
            if(bytes.length>SpreadsheetMergeCodec.MAX_BYTES)throw new IllegalArgumentException("Spreadsheet exceeds 2 MiB");
            return new String(bytes,StandardCharsets.UTF_8);
        }catch(IOException e){throw new IllegalStateException("Cannot read compared spreadsheet",e);}
    }
    public static void remember(IComparisonSession session,SolidResourceComparisonNode node,String xml) {
        synchronized(SAVED){SAVED.computeIfAbsent(session,s->new HashMap<>()).put(node.bmGetId(),new Saved(EdtComparisonService.hash(xml),fingerprints(session,node)));}
    }
    private static void validate(IComparisonSession session,SolidResourceComparisonNode node) {
        if(dirty(session))throw new IllegalStateException("Unsaved spreadsheet result: save or discard the editor before merging");
        SpreadsheetMergeSemantics.validate(session,node);
        var custom=node.getMergeSettings().getCustomSettings();
        if(!(custom instanceof TextNodeCustomMergeSettings text))throw new IllegalStateException("Spreadsheet result missing");
        String xml=text.getCustomMergeResult();SpreadsheetMergeCodec.load(xml,session.getDataSource(ComparisonSide.MAIN).getDtProject(),org.eclipse.emf.common.util.URI.createURI("memory:/validate.mxlx"));
        Saved saved;synchronized(SAVED){saved=SAVED.getOrDefault(session,Map.of()).get(node.bmGetId());}
        if(saved==null || !saved.resultHash().equals(EdtComparisonService.hash(xml)) || !saved.sides().equals(fingerprints(session,node)))
            throw new IllegalStateException("Spreadsheet result/source changed: reopen and save the result again");
    }
    private static Class<?>[] participantInterfaces(IComparisonParticipant original) {
        var types=new LinkedHashSet<Class<?>>();types.add(IComparisonParticipant.class);
        for(Class<?> type=original.getClass();type!=null;type=type.getSuperclass())for(Class<?> i:type.getInterfaces())
            if(java.lang.reflect.Modifier.isPublic(i.getModifiers()))types.add(i);
        return types.toArray(Class<?>[]::new);
    }
    public static synchronized boolean installed(){return participants!=null;}
    private static Object dispatch(IComparisonParticipant original,Method method,Object[] args)throws Throwable {
        String name=method.getName();
        if(name.equals("supportsCustomMerging") && supports((ComparisonNode)args[0]))return true;
        if(name.equals("validateMerge")) {
            var session=((IMergeSession)args[0]).getComparisonSession();var node=(ComparisonNode)args[2];
            @SuppressWarnings("unchecked") var problems=(List<MergeValidationProblem>)args[3];
            if(dirty(session)){problems.add(new MergeValidationProblem(node,"Save or discard the unsaved spreadsheet result"));return null;}
            if(original.getClass().getName().equals(SOLID_PARTICIPANT)) {
                var context=(ComparisonContext)args[1];var queue=new ArrayDeque<ComparisonNode>();queue.add(node);int seen=0;
                while(!queue.isEmpty()) {
                    var next=session.getNode(context,queue.remove().bmGetId());if(++seen>100000)throw new IllegalStateException("Comparison exceeds spreadsheet validation limit");
                    if(supports(next) && next.getMergeSettings().isMustBeMerged() && next.getMergeSettings().getMergeRule()==MergeRule.CUSTOM_MERGE)
                        try{validate(session,(SolidResourceComparisonNode)next);}catch(RuntimeException e){problems.add(new MergeValidationProblem(next,e.getMessage()));}
                    queue.addAll(next.getChildren());
                }
            }
        }
        if(name.equals("merge") && supports((ComparisonNode)args[0])) {
            var node=(SolidResourceComparisonNode)args[0];var context=(MergeContext)args[1];
            if(node.getMergeSettings().getMergeRule()==MergeRule.CUSTOM_MERGE) {
                validate(context.mergeSession.getComparisonSession(),node);
                byte[] bytes=SpreadsheetMergeCodec.checkedBytes(((TextNodeCustomMergeSettings)node.getMergeSettings().getCustomSettings()).getCustomMergeResult());
                MergeUtils.addPostponedMergeOperation(context,node,node.getMainQualifyingType(),(id,converter)->s->new ByteArrayInputStream(bytes),EdtComparisonService.converter());
                return Status.OK_STATUS;
            }
        }
        if((name.equals("saveCustomSettings") || name.equals("restoreCustomSettings")) && supports((ComparisonNode)args[0])) {
            if(name.equals("saveCustomSettings"))MergeUtils.saveCustomSettings((ComparisonNode)args[0],(SerializableMergeSettings)args[1],"bridgeSpreadsheet");
            else MergeUtils.restoreCustomSettings((ComparisonNode)args[0],(SerializableMergeSettings)args[1],"bridgeSpreadsheet");
            return null;
        }
        try{return method.invoke(original,args);}catch(InvocationTargetException e){throw e.getCause();}
    }
}

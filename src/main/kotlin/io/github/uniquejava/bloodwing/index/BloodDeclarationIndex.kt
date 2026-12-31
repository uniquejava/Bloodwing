package io.github.uniquejava.bloodwing.index

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScopesCore
import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.FileBasedIndexExtension
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.ID
import com.intellij.util.io.DataExternalizer
import com.intellij.util.io.DataInputOutputUtil
import com.intellij.util.io.EnumeratorStringDescriptor
import com.intellij.util.io.IOUtil
import io.github.uniquejava.bloodwing.BloodFileType
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration.Kind
import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.BloodTypeParameter
import io.github.uniquejava.bloodwing.lang.analysis.BloodVariant
import io.github.uniquejava.bloodwing.lang.analysis.entryName
import io.github.uniquejava.bloodwing.lang.analysis.mainDeclarations
import io.github.uniquejava.bloodwing.project.BloodSources
import io.github.uniquejava.bloodwing.project.bloodSources
import io.github.uniquejava.bloodwing.project.packageSources
import java.io.DataInput
import java.io.DataOutput

// Impossible as a namespace. Find all package entry points with one scoped query.
private const val ENTRIES = "<main>"

/** The index owns file identity. A move or manifest edit must never require re-lexing siblings. */
internal class BloodDeclarationIndex : FileBasedIndexExtension<String, List<BloodDeclaration>>() {
    override fun getName() = NAME
    override fun getVersion() = 12
    override fun dependsOnFileContent() = true
    override fun getInputFilter() = DefaultFileTypeSpecificInputFilter(BloodFileType.INSTANCE)
    override fun getKeyDescriptor() = EnumeratorStringDescriptor.INSTANCE
    override fun getValueExternalizer(): DataExternalizer<List<BloodDeclaration>> = Declarations
    override fun getIndexer() = DataIndexer<String, List<BloodDeclaration>, FileContent> { input ->
        val file = BloodAnalysis(input.contentAsText, "")
        val mains = file.mainDeclarations()
        if (mains.isEmpty()) file.namespaces else file.namespaces + (ENTRIES to mains)
    }

    companion object {
        val NAME = ID.create<String, List<BloodDeclaration>>("io.github.uniquejava.bloodwing.declarations")
    }
}

private object Declarations : DataExternalizer<List<BloodDeclaration>> {
    override fun save(out: DataOutput, value: List<BloodDeclaration>) {
        DataInputOutputUtil.writeSeq(out, value) { d ->
            out.writeInt(d.offset)
            IOUtil.writeUTF(out, d.namespace)
            out.writeByte(d.kind.ordinal)
            IOUtil.writeUTF(out, d.name)
            out.writeBoolean(d.isPrivate)
            out.writeBoolean(d.fallible)
            IOUtil.writeUTF(out, d.owner.orEmpty())
            IOUtil.writeUTF(out, d.declaredType)
            IOUtil.writeUTF(out, d.effects)
            DataInputOutputUtil.writeSeq(out, d.typeParameters) {
                IOUtil.writeUTF(out, it.name)
                IOUtil.writeUTF(out, it.bounds)
            }
            when (d.kind) {
                Kind.ENUM -> DataInputOutputUtil.writeSeq(out, d.variants) {
                    IOUtil.writeUTF(out, it.name)
                    writeSymbols(out, it.fields)
                }
                Kind.STRUCT -> writeSymbols(out, d.fields)
                else -> writeSymbols(out, d.parameters)
            }
        }
    }

    private fun writeSymbols(out: DataOutput, symbols: List<BloodSymbol>) {
        DataInputOutputUtil.writeSeq(out, symbols) {
            IOUtil.writeUTF(out, it.name)
            IOUtil.writeUTF(out, it.declaredType)
            out.writeBoolean(it.hasDefault)
            out.writeBoolean(it.isPrivate)
            IOUtil.writeUTF(out, it.mode)
        }
    }

    private fun readSymbols(input: DataInput): List<BloodSymbol> = DataInputOutputUtil.readSeq(input) {
        BloodSymbol(IOUtil.readUTF(input), IOUtil.readUTF(input),
            hasDefault = input.readBoolean(), isPrivate = input.readBoolean(), mode = IOUtil.readUTF(input))
    }

    override fun read(input: DataInput): List<BloodDeclaration> = DataInputOutputUtil.readSeq(input) {
        val offset = input.readInt()
        val namespace = IOUtil.readUTF(input)
        val kind = Kind.entries[input.readUnsignedByte()]
        val name = IOUtil.readUTF(input)
        val isPrivate = input.readBoolean()
        val fallible = input.readBoolean()
        val owner = IOUtil.readUTF(input).ifEmpty { null }
        val type = IOUtil.readUTF(input)
        val effects = IOUtil.readUTF(input)
        val typeParameters = DataInputOutputUtil.readSeq(input) {
            BloodTypeParameter(IOUtil.readUTF(input), IOUtil.readUTF(input))
        }
        val declaration = BloodDeclaration("", offset, namespace, kind, name, isPrivate, owner, type,
            fallible = fallible, effects = effects, typeParameters = typeParameters)
        when (kind) {
            Kind.ENUM -> declaration.copy(variants = DataInputOutputUtil.readSeq(input) {
                BloodVariant(IOUtil.readUTF(input), readSymbols(input))
            })
            Kind.STRUCT -> declaration.copy(fields = readSymbols(input))
            else -> declaration.copy(parameters = readSymbols(input))
        }
    }
}

internal fun PsiFile.siblingDeclarations(namespace: String): List<BloodDeclaration> {
    if (DumbService.isDumb(project) || namespace.startsWith('<')) return emptyList()
    return packageDeclarations(namespace, virtualFile?.bloodSources() ?: return emptyList())
}

internal fun PsiFile.packageEntries(): List<String> {
    if (DumbService.isDumb(project)) return emptyList()
    val sources = virtualFile?.packageSources() ?: return emptyList()
    return packageDeclarations(ENTRIES, sources).map { it.entryName }.distinct()
}

private fun PsiFile.packageDeclarations(key: String, sources: BloodSources): List<BloodDeclaration> {
    val current = virtualFile
    val scope = GlobalSearchScopesCore.directoryScope(project, sources.root, true)
    return try {
        buildList {
            FileBasedIndex.getInstance().processValues(BloodDeclarationIndex.NAME, key, null, { file, declarations ->
                ProgressManager.checkCanceled()
                if (file != current && file in sources) {
                    // Bare names and record fields are shared. Private associated calls are file-local.
                    val source = file.url
                    for (declaration in declarations) {
                        ProgressManager.checkCanceled()
                        if (declaration.isPrivate && declaration.kind == Kind.ASSOCIATED) continue
                        add(declaration.copy(source = source))
                    }
                }
                true
            }, scope)
        }
    } catch (_: IndexNotReadyException) {
        emptyList()
    }
}

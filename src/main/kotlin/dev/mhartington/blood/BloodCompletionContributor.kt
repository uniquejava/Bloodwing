package dev.mhartington.blood

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.template.Template
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import dev.mhartington.blood.editor.bloodIndent

private const val MAIN_SIGNATURE = "pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError }"

class BloodCompletionContributor : CompletionContributor(), DumbAware {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        if (parameters.completionType != CompletionType.BASIC) return
        val token = parameters.position.node.elementType
        if (BloodTokenTypes.COMMENTS.contains(token) || BloodTokenTypes.STRINGS.contains(token)) return
        val source = parameters.editor.document.immutableCharSequence
        val offset = parameters.offset
        var start = offset
        while (start > 0 && (source[start - 1].isLetterOrDigit() || source[start - 1] == '_')) start--
        val effectsOnly = start == offset && source.getOrNull(start - 1) != '.' && parameters.isAutoPopup
        val matches = result.withPrefixMatcher(source.subSequence(start, offset).toString())
        for (item in BloodCompletions(source, start).suggestions(allowFill = start == offset, effectsOnly = effectsOnly)) {
            var element = LookupElementBuilder.create(item.name).withTypeText(item.type, true)
            if (item.name.startsWith("std.")) element = element.withLookupString(item.name.substringAfterLast('.'))
            if (item.snippet == Snippet.Main || item.snippet == Snippet.HelloWorld) {
                val hello = item.snippet == Snippet.HelloWorld
                val preview = if (hello) "pub fn main() { … Hello World … }" else MAIN_SIGNATURE
                element = element.withTailText("  $preview", true).withInsertHandler { context, _ ->
                    entryPoint(context, hello)
                }
            } else if (item.snippet is Output) {
                val output = item.snippet
                val preview = "${item.name}  ${output.beforeMessage}…${output.afterMessage}"
                val stream = if (output == Output.ERROR) "stderr" else "stdout"
                val print = element.withPresentableText(preview).withTailText("  $stream", true)
                    .withInsertHandler { context, _ ->
                        if (acceptsTemplate(context)) startTemplate(context) {
                            addOutput(output, "")
                            addEndVariable()
                        }
                    }
                val priority = if (output == Output.LINE) 1.0 else 0.0
                matches.addElement(PrioritizedLookupElement.withPriority(print, priority))
                continue
            } else if (item.snippet == Snippet.EffectValue) {
                val wrapped = "{ " + item.name + " }"
                element = element.withPresentableText(wrapped).withInsertHandler { context, _ ->
                    val from = context.startOffset
                    context.document.replaceString(from, context.tailOffset, wrapped)
                    context.editor.caretModel.moveToOffset(from + wrapped.length)
                }
            } else if (item.snippet == Snippet.EffectKeyword) {
                element = element.withTailText(" { … }", true).withInsertHandler { context, _ ->
                    if (context.completionChar == ' ') context.setAddCompletionChar(false)
                    val end = context.tailOffset
                    context.document.insertString(end, " {  }")
                    context.editor.caretModel.moveToOffset(end + 3)
                    AutoPopupController.getInstance(context.project).scheduleAutoPopup(context.editor)
                }
            } else if (item.fillFields.isNotEmpty()) {
                val action = element.withInsertHandler { context, _ -> fillFields(context, item.fillFields) }
                matches.addElement(PrioritizedLookupElement.withPriority(action, -1.0))
                continue
            } else if (item.initializerField) {
                element = element.withInsertHandler { context, _ ->
                    if (context.completionChar == ':') context.setAddCompletionChar(false)
                    insertFieldSeparator(context)
                }
            } else if (item.args != null) {
                element = element.withTailText("(${item.args})", true).withInsertHandler { context, _ ->
                    val end = context.tailOffset
                    if (context.completionChar == '(') context.setAddCompletionChar(false)
                    val existing = context.document.charsSequence.getOrNull(end) == '('
                    if (!existing) context.document.insertString(end, "()")
                    val empty = context.document.charsSequence.getOrNull(end + 1) == ')'
                    context.editor.caretModel.moveToOffset(end + if (item.args.isEmpty() && empty) 2 else 1)
                }
            }
            matches.addElement(element)
        }
    }

    private fun startTemplate(context: InsertionContext, build: Template.() -> Unit) {
        val start = context.startOffset
        context.document.deleteString(start, context.tailOffset)
        context.editor.caretModel.moveToOffset(start)
        val manager = TemplateManager.getInstance(context.project)
        val template = manager.createTemplate("", "")
        template.isToReformat = false
        template.setToIndent(false)
        template.build()
        manager.startTemplate(context.editor, template)
    }

    private fun acceptsTemplate(context: InsertionContext) = when (context.completionChar) {
        Lookup.NORMAL_SELECT_CHAR, Lookup.REPLACE_SELECT_CHAR, Lookup.AUTO_INSERT_SELECT_CHAR -> true
        else -> false
    }

    private fun entryPoint(context: InsertionContext, hello: Boolean) {
        if (!acceptsTemplate(context)) return
        startTemplate(context) {
            addTextSegment("$MAIN_SIGNATURE {\n" + bloodIndent(context.project))
            if (hello) addOutput(Output.LINE, "Hello World") else addEndVariable()
            addTextSegment("\n}")
            if (hello) addEndVariable()
        }
    }

    private fun Template.addOutput(output: Output, message: String) {
        addTextSegment(output.beforeMessage)
        addVariableSegment("message")
        addVariable("message", "", "\"$message\"", true)
        addTextSegment(output.afterMessage)
    }

    private fun fillFields(context: InsertionContext, fields: List<String>) = startTemplate(context) {
        val start = context.editor.caretModel.offset
        val document = context.document
        val line = document.getLineNumber(start)
        val text = document.charsSequence
        val prefix = text.subSequence(document.getLineStartOffset(line), start)
        val separator = if (prefix.isBlank()) ",\n$prefix" else ", "
        val suffix = text.subSequence(start, document.getLineEndOffset(line)).trimStart()
        val needsComma = suffix.isNotEmpty() && suffix.first() !in ",}" && !suffix.startsWith("//")
        fields.forEachIndexed { index, name ->
            if (index > 0) addTextSegment(separator)
            addTextSegment("$name: ")
            addVariableSegment("value$index")
            addVariable("value$index", "", "\"\"", true)
        }
        addEndVariable()
        if (needsComma) addTextSegment(",")
    }

    private fun insertFieldSeparator(context: InsertionContext) {
        val document = context.document
        val end = context.tailOffset
        val lexer = BloodLexer()
        lexer.start(document.charsSequence, context.startOffset, document.textLength, 0)
        fun nextToken() {
            do {
                lexer.advance()
            } while (lexer.tokenType == TokenType.WHITE_SPACE || BloodTokenTypes.COMMENTS.contains(lexer.tokenType))
        }

        // Tab replaces the rest of the identifier. Enter normally leaves it behind.
        val nameEnd = lexer.tokenEnd
        nextToken()
        if (lexer.tokenType == BloodTokenTypes.COLON) {
            nextToken()
            val value = lexer.tokenStart - (nameEnd - end)
            if (nameEnd > end) document.deleteString(end, nameEnd)
            context.editor.caretModel.moveToOffset(value)
        } else {
            document.replaceString(end, nameEnd, ": ")
            context.editor.caretModel.moveToOffset(end + 2)
        }
    }
}

class BloodDotHandler : TypedHandlerDelegate() {
    private val effectPrefix = Regex("""\b(?:needs|fails)(?:\s*\{(?:[^{}]*,)?)?\s*$""")

    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (file !is BloodFile) return Result.CONTINUE
        if (charTyped != '.') {
            if (charTyped != ' ' && charTyped != '{') return Result.CONTINUE
            val end = editor.caretModel.offset
            val doc = editor.document
            val start = doc.getLineStartOffset(doc.getLineNumber(end))
            if (!effectPrefix.containsMatchIn(doc.charsSequence.subSequence(start, end))) return Result.CONTINUE
        }
        AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
        return Result.STOP
    }
}

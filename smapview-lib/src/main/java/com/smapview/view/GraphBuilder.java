package com.smapview.view;

import java.util.Date;
import java.util.Map.Entry;
import java.util.Stack;
import java.util.function.Consumer;

import com.smapview.view.ViewNode.NodeFlag;

public class GraphBuilder implements AutoCloseable {

	enum BuildStrategy {
		GROUP_WITH_SUBTREE,
		DELEGATE_TO_GROUP,
		BUILD_DIRECTLY
	}
	
	class BuildContext extends NodeData {

		final BuildContext parent;
		
		final GraphFieldSet fieldSet;
		
		final BuildStrategy strategy;
		
		String nodePath;
		
		BuildContext(NodeType nodeType) {
			this(nodeType, nodeType.fieldSet);
		}

		BuildContext(NodeType nodeType, GraphFieldSet fieldSet) {
			super(nodeType);
			this.parent = getCurrent();
			this.fieldSet = fieldSet;
			if (buildStack.isEmpty()) strategy = nodeType.groupBuild? 
					BuildStrategy.GROUP_WITH_SUBTREE : BuildStrategy.BUILD_DIRECTLY;
			else switch (buildStack.peek().strategy) {
			case BUILD_DIRECTLY:
				strategy = nodeType.groupBuild? BuildStrategy.GROUP_WITH_SUBTREE 
						: BuildStrategy.BUILD_DIRECTLY;
				break;
			case DELEGATE_TO_GROUP:
			case GROUP_WITH_SUBTREE:
				strategy = BuildStrategy.DELEGATE_TO_GROUP;
				break;
			default:
				throw new Error();
			}
			buildStack.push(this);
		}
		
		boolean isRoot() {
			return parent == null;
		}
		
		boolean hadBuildRequested() {
			return viewNode != null && viewNode.hasAny(NodeFlag.IN_BATCH, 
					NodeFlag.CREATED, NodeFlag.UPDATED);
		}
		
		String getBasePath() {
			return parent == null ? null
					: Common.toPath(parent.nodePath, parentPath.fieldName);
		}
		
		void mapToGraph() throws GraphBuilderException, ViewRequestException {
			if (parent == null) {
				viewNode = update.getOrCreateRoot(this);;
				nodePath = "/";
			}
			else {
				nodePath = Common.toPath(parent.nodePath, 
						parentPath.fieldName, getPointer());
				viewNode = update.getNode(nodePath);
				if (viewNode == null) {
					viewNode = new ViewNode(parent.viewNode);
					viewNode.add(NodeFlag.NEW, NodeFlag.BUILDING);
					update.mapNode(nodePath, viewNode);
				} else if (viewNode.parentNode == parent.viewNode) {
					viewNode.add(NodeFlag.BUILDING);
				} else {
					throw new GraphBuilderException("Duplicate node reference");
				}
			}
		}
		
		void build() throws GraphBuilderException, ViewRequestException {
			// for root node the real build was done in mapToGraph()
			// so here we just handle builds for non-root nodes
			if (this != buildStack.getFirst()) {
				if (viewNode == null) mapToGraph();
				else if (hadBuildRequested()) throw new IllegalStateException();
				checkMandatoryFields();
				update.collectJoinValues(this, parent);			
				addToBatch();
			}
		}
		
		private void addToBatch() 
				throws GraphBuilderException, ViewRequestException 
		{
			Common.trace("Adding to mutation batch: %s", this);
			if (batch == null) {
				batch = new MutationBatch(GraphBuilder.this, MUTATION_BATCH_SIZE);
			}
			batch.add(this);
			if (batch.size() == MUTATION_BATCH_SIZE) flushBatch();
		}
						
	} 
	
	static final int MUTATION_BATCH_SIZE = 50;
	
	final GraphUpdate update;
		
	final Stack<BuildContext> buildStack = new Stack<>();
		
	private MutationBatch batch = null;
	
	private Entry<NodeField,GraphFieldSet> buildPath = null;
		
	GraphBuilder(GraphUpdate update) {
		this.update = update;
	}
	
	public GraphBuilder setLinkSpaces(String... spaceNames) {
		if (!buildStack.isEmpty()) throw new IllegalStateException();
		else update.setLinkSpaces(spaceNames);
		return this;
	}
	
	public GraphBuilder path(String pathField) {
		if (buildStack.isEmpty()) throw new IllegalStateException();
		buildPath = getCurrent().fieldSet.getPath(pathField);
		if (buildPath == null) throw new IllegalArgumentException(
				"Cannot resolve path field: " + pathField);
		return this;
	}

	public GraphBuilder node(String nodeType) 
			throws GraphBuilderException, ViewRequestException 
	{
		NodeType resolvedType = update.context.view.getNodeType(nodeType);
		if (buildStack.isEmpty()) {
			if (!update.context.view.getRootType().isImplementedBy(resolvedType)) {
				throw new GraphBuilderException("Invalid node type for root node");
			}
			// root node build context
			new BuildContext(resolvedType);
		}
		else {
			if (buildPath != null) {
				if (!buildPath.getKey().getValueNodeType().isImplementedBy(resolvedType)) {
					throw new GraphBuilderException("Invalid node type for selected path");
				}
			}
			else {
				buildPath = getCurrent().fieldSet.getDefaultPathTo(resolvedType);
			}
			BuildContext currentNode = getCurrent();
			if (!currentNode.hasPointer()) {
				throw new GraphBuilderException("Parent pointer field not set: " + 
						currentNode.nodeType.fieldSet.pointerField);
			}
			currentNode.mapToGraph();
			if (currentNode.strategy == BuildStrategy.BUILD_DIRECTLY
					&& currentNode.viewNode.getNodeId() == null) 
			{
				currentNode.build();
				flushBatch();
			}
			BuildContext childNode = new BuildContext(resolvedType, buildPath.getValue());
			childNode.parentPath = buildPath.getKey();
			childNode.parentType = currentNode.nodeType;
			if (childNode.strategy == BuildStrategy.DELEGATE_TO_GROUP) {
				currentNode.add(buildPath.getKey(), childNode);
			}
			buildPath = null;
		}
		return this;
	}

	public GraphBuilder set(String field, String value) 
			throws GraphBuilderException 
	{
		NodeData data = getCurrent();
		NodeField sfield = data.nodeType.getField(field);
		if (sfield == null) throw new GraphBuilderException("Unknown field " +
				data.nodeType.typeName + "." + field);
		else {
			if (sfield.isList()) safeSet(data, sfield, new String[] { value });
			else safeSet(data, sfield, value);
			return this;
		}
	}

	public GraphBuilder set(String field, String[] values) 
			throws GraphBuilderException 
	{
		return safeSet(field, values);
	}

	public GraphBuilder set(String field, Date value) 
			throws GraphBuilderException 
	{
		return safeSet(field, value);
	}

	private GraphBuilder safeSet(String field, Object value) 
			throws GraphBuilderException 
	{
		NodeData data = getCurrent();
		safeSet(data, data.nodeType.getField(field), value);
		return this;
	}

	private static void safeSet(NodeData data, NodeField field, Object value) 
			throws GraphBuilderException 
	{
		if (field.isLink()) {
			if (field.isList()) data.set(field, toJoinValues(field, (String[])value));
			else data.set(field, toJoinValues(field, (String)value));
		}
		else try {
			data.set(field, value);
		}
		catch (IllegalArgumentException e) {
			throw new GraphBuilderException(e.getMessage());
		}
	}
	
	static JoinValue[] toJoinValues(NodeField linkField, String... values) {
		JoinValue[] result = new JoinValue[values.length];
		LinkStrategy ls = linkField.getLinkStrategy();
		if (ls.singleJoin != null) for (int i=0; i<values.length; i++) {
			result[i] = new JoinValue(values[i], ls.singleJoin.joinId);
		}
		else loopValues: for (int i=0; i<values.length; i++) {
			String strVal = values[i];
			for (JoinStrategy js : ls.joinStrategies) {
				if (strVal.length() > (js.keyName.length() + 1)
						&& strVal.startsWith(js.keyName)
						&& strVal.charAt(js.keyName.length()) == ':')
				{
					String joinKey = strVal.substring(js.keyName.length() + 1);
					result[i] = new JoinValue(joinKey, js.joinId);
					continue loopValues;
				}
				else throw new IllegalArgumentException(
						"Value not matching any join key: " + strVal);
			}
		}
		return result;
	}

	public GraphBuilder endNode() 
			throws GraphBuilderException, ViewRequestException 
	{
		if (getCurrent().getPointer() == null) {
			throw new GraphBuilderException("Missing pointer value " 
					+ getCurrent().getPointerField());
		}
		switch (buildStack.size()) {
		case 0 : 
			throw new IllegalStateException();
		case 1:
			flushBatch();
			update.buildComplete();
			break;
		default:
			try {
				BuildContext context = getCurrent();
				context.mapToGraph();
				switch (context.strategy) {
				case GROUP_WITH_SUBTREE:
				case BUILD_DIRECTLY:
					if (! context.hadBuildRequested()) {
						context.build();
					}
					break;
				default:
				}
			}
			catch (IllegalStateException e) {
				throw new GraphBuilderException(e.getMessage());
			}
			break;
		}
		buildStack.pop();
		return this;
	}
			
	@Override
	public void close() 
			throws Exception 
	{
		update.builderClosed();
	}
	
	BuildContext getCurrent() {
		return buildStack.isEmpty()? null : buildStack.peek();
	}
		
	private void flushBatch() throws ViewRequestException {
		if (batch != null) {
			batch.execute();
			batch = null;
		}
	}
			
	public GraphBuilder with(Consumer<GraphBuilder> consumer) {
		consumer.accept(this);
		return this;
	}
	
	public void cancel(int nodeLevel) {
		while (buildStack.size() > nodeLevel) buildStack.pop();
	}
				
}

package com.smapview.view;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.function.Consumer;

import com.smapview.view.GraphFieldSet.FieldRole;
import com.smapview.view.JoinValueMap.TargetCountException;
import com.smapview.view.LinkUpdater.Link;
import com.smapview.view.LinkUpdater.LinkContext;
import com.smapview.view.ViewNode.NodeFlag;
import com.smapview.view.ViewUpdate.LinkSpace;

import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.stream.JsonParser;

/**
 * Groups all operations to update a single node tree graph.
 */
class GraphUpdate implements LinkContext {

	class RootNode extends ViewNode {

		final String pointer;

		final NodeType type;

		public RootNode(String pointer, NodeType type) throws ViewRequestException {
			super(null);
			this.pointer = pointer;
			this.type = type;
			setNodeId(getRootNodeId());
			if (getNodeId() == null) createRootNode();
		}

		String getRootNodeId() throws ViewRequestException {
			NodeField idField = type.getIdField();
			NodeField pointerField = type.getPointerField();
			ViewRequest request = new ViewRequest(context.view, "%s { %s, %s}", 
					type.toQueryName(), idField.fieldName, pointerField.fieldName);
			JsonArray data = request.execToObject()
					.getJsonArray(type.toQueryName());
			for (int i=0; i<data.size(); i++) {
				JsonObject info = data.getJsonObject(i);
				if (pointer.equals(info.getString(pointerField.fieldName))) {
					return info.getString(idField.fieldName); 
				}
			}
			return null;
		}

		void createRootNode() throws ViewRequestException {
			NodeData data = new NodeData(type);
			data.unsafeSet(type.getPointerField(), pointer);
			ViewRequest request = context.view.newGraphqlMutation();
			String alias = request.writeAdd(data);
			JsonArray result = request.execToObject()
					.getJsonObject(alias)
					.getJsonArray(type.toFieldName());
			for (int i=0; i<result.size(); i++) {
				JsonObject obj = result.getJsonObject(i);
				setNodeId(obj.getString("id", null));
			}
			if (getNodeId() == null) throw new ViewRequestException("Failed to create root node");
			add(NodeFlag.NEW);
		}

		@Override
		List<LinkSpace> getLinkScope() {
			return linkScope;
		}

	}

	final ViewUpdate context;

	private GraphBuilder builder;

	private RootNode rootInfo; 

	private List<LinkSpace> linkScope = Arrays.asList();

	private final Map<String, ViewNode> nodeMap = new HashMap<>(20000);
	
	private final JoinValueMap joinValues = new JoinValueMap(JoinScope.GRAPH);
	
	GraphUpdate(ViewUpdate viewUpdate) throws ViewRequestException {
		this.context = viewUpdate;
		this.builder = new GraphBuilder(this);
	}

	synchronized boolean hasBuilder() {
		return builder != null;
	}

	/**
	 * Gets the graph node builder
	 * 
	 * @return The node builder, or null if builder was closed.
	 */
	synchronized GraphBuilder getBuilder() {
		if (builder != null)
			return builder;
		else
			throw new IllegalStateException();
	}

	synchronized void builderClosed() {
		if (builder != null) {
			joinValues.clear();
			nodeMap.clear();
			builder = null;
		}
	}

	synchronized void buildComplete() throws ViewRequestException {
		if (builder != null) {
			LinkUpdater linkUpdater = new LinkUpdater(joinValues, this);
			linkUpdater.updateLinks();
			nodeMap.clear();
			builder = null;
		}
	}

	void setLinkSpaces(String... spaceNames) {
		linkScope = Collections.unmodifiableList(context.selectLinkSpaces(spaceNames));
	}
	
	RootNode getOrCreateRoot(NodeData data) throws ViewRequestException {
		if (rootInfo == null) {
			rootInfo = new RootNode(data.getPointer(), data.nodeType);
			data.viewNode = rootInfo;
			nodeMap.put("/", rootInfo);
			if (! rootInfo.has(NodeFlag.NEW)) collectNodes();
		}
		return rootInfo;
	}
	
	RootNode getRootInfo() {
		return rootInfo;
	}

	ViewNode readNodeInfo(ViewNode baseNode, String basePath, 
			GraphFieldSet fieldSet, JsonObject fieldSetData) throws ViewRequestException 
	{
		Common.trace("Reading node info, base path = %s, data = %s", basePath, fieldSetData);
		// collect main node attributes: id, pointer and timestamp
		String id = null, pointer = null;
		long timestamp = 0;
		for (String key : fieldSetData.keySet()) {
			FieldRole role = fieldSet.getFieldRole(key);
			if (role != null) switch (role) {
			case ID:
				id = fieldSetData.getString(key);
				break;
			case TIMESTAMP:
				timestamp = Common.parseTime(fieldSetData.getString(key));
				break;
			case POINTER:
				pointer = fieldSetData.getString(key);
				break;
			default:
				break;
			}
		}
		if (pointer == null) throw new ViewRequestException("Missing node info: pointer");
		if (id == null) throw new ViewRequestException("Missing node info: id");
		String path = basePath + "/" + pointer;
		ViewNode info = nodeMap.get(path);
		if (info == null) {
			info = new ViewNode(baseNode);
			mapNode(path, info);
		}
		info.timestamp = timestamp;
		info.setNodeId(id);
		Common.trace("Mapped node %s to path %s", info.getNodeId(), path);
		// explore child nodes
		for (String key : fieldSetData.keySet()) {
			FieldRole role = fieldSet.getFieldRole(key);
			if (role != null) switch (role) {
			case PATH:
				GraphFieldSet childFieldSet = fieldSet.getPathFieldSet(key);
				if (childFieldSet == null) {
					throw new ViewRequestException("Cannot find path: " + key);
				}
				else {
					String childPath = path + "/" + key;
					JsonArray array = fieldSetData.getJsonArray(key);
					for (int i = 0; i<array.size(); i++) {
						readNodeInfo(info, childPath, childFieldSet, 
								array.getJsonObject(i));
					}
				}
				break;
			default:
				break;
			}
		}
		return info;
	}
	
	void collectNodes() throws ViewRequestException {
		Common.trace("Start collecting node info");
		ViewRequest request = context.view.newGraphqlQuery();
		request.writeGet(rootInfo.type, rootInfo.getNodeId());
		int depth = 0;
		try (JsonParser parser = request.execToParser()) {
			Entry<NodeField,GraphFieldSet> path = null;
			while (parser.hasNext()) {
				JsonParser.Event event = parser.next();
				switch(event) {
				case KEY_NAME:
					path = rootInfo.type.fieldSet.getPath(parser.getString());
					break;
				case START_OBJECT:
					if (++depth == 2) {
						if (path == null) throw new ViewRequestException("Unknown path");
						readNodeInfo(rootInfo, "/" + path.getKey().fieldName, 
								path.getValue() , parser.getObject());
						--depth;
					}
					break;
				case END_OBJECT:
					if (--depth == 0) return;
				default:
					break;
				}
			}
		}
		finally {
			if (depth == 0) Common.trace("Completed node info collection");
			else Common.trace("Cannot complete node info collection");
		}
	}
	
	void mapNode(String nodePath, ViewNode node) {
		nodeMap.put(nodePath, node);
	}
	
	ViewNode getNode(String nodePath) {
		return nodeMap.get(nodePath);
	}

	@Override
	public View getView() {
		return context.view;
	}

	@Override
	public boolean isGlobalContext() {
		return false;
	}

	@Override
	public void queryExistingLinks(Consumer<Link> action) {
		// TODO Auto-generated method stub
	}

	void collectJoinValues(NodeData data, NodeData parent) throws GraphBuilderException {
		LinkEndpoint endpoint = data.viewNode.asEndpoint();
		// bind as source to data-set join values 
		for (NodeField field : data.getFields()) {
			if (field.isLink()) {
				JoinValue[] values = data.unsafeGet(field);
				for (JoinValue jval : values) {
					JoinStrategy js = context.view.getJoinStrategy(jval.joinId); 
					JoinValueMap map = js.joinScope == JoinScope.GRAPH? 
							joinValues : context.joinValues;
					// case of mandatory single link: must be resolved directly  
					if (field.isMandatory() && !field.isList()) {
						try {
							LinkEndpoint target = map.getTarget(endpoint, jval);
							if (target.nodeId == null) {
								throw new GraphBuilderException(String.format(
										"Link target not created for %s join value %s",
										field, jval));
							}
							else data.unsafeSet(field, target);
						} catch (TargetCountException e) {
							throw new GraphBuilderException(e);
						}
					}
					// all other links will be resolved later
					else map.bindSource(endpoint, jval);
				}
			}
			else if (field.isPath()) {
				List<NodeData> list = data.unsafeGet(field);
				for (NodeData childData : list) {
					collectJoinValues(childData, data); 
				}
			}
		}
		// bind as target based on join value expressions
		for (JoinValueExpr jvex : data.nodeType.getJoinValueExprs()) {
			JoinStrategy js = context.view.getJoinStrategy(jvex.joinId); 
			JoinValueMap map = js.joinScope == JoinScope.GRAPH? 
					joinValues : context.joinValues;
			for (String strVal : jvex.eval(data, parent)) {
				map.bindTarget(endpoint, new JoinValue(strVal, jvex.joinId));
			}
		}
	}

}

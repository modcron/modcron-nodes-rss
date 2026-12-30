// SPDX-License-Identifier: Apache-2.0
package com.modcron.nodes.rss;

import com.modcron.node.Field;
import com.modcron.node.FieldKind;
import com.modcron.node.NodeError;
import com.modcron.node.NodeHost;
import com.modcron.node.ServiceType;

/**
 * How to sign in to a feed that is not public: a user name and password, a bearer token, or a key
 * sent as a query parameter. Kept in the server's encrypted secrets file, never in a node's feed address. It is sent
 * only to the host of the feed address the node was given, never to the host a redirect leads to.
 */
@ServiceType(
    id = "feed-sign-in",
    name = "Feed sign-in",
    description =
        "What a feed that is not public asks for: a user name and password, a bearer token, or a key"
            + " sent as a query parameter (such as ?key=...). Pick it in the Feed In or Feed Read"
            + " node's Feed sign-in field, and keep anything secret out of the feed address. It is"
            + " sent only to the host named in the feed address, never to a host a redirect leads to.",
    icon = "key")
public record FeedSignIn(
    @Field(label = "User name", help = "With the password: HTTP basic sign-in. Leave empty for none.")
        String user,
    @Field(
            label = "Password",
            kind = FieldKind.SECRET,
            help = "The password for the user name. Kept in the server's encrypted secrets file; never in a log line or an error.")
        String password,
    @Field(
            label = "Bearer token",
            kind = FieldKind.SECRET,
            help = "Sent as Authorization: Bearer <token>. Use it instead of a user name and password.")
        String token,
    @Field(
            label = "Query parameter name",
            help = "For a feed whose address takes a key, such as key in ?key=...: the name. The value is below.")
        String queryName,
    @Field(
            label = "Query parameter value",
            kind = FieldKind.SECRET,
            help = "The key, added to the feed address as the parameter above at each call, never saved in the address.")
        String queryValue) {

  /** The sign-in a node names, or null when it names none. */
  static FeedSignIn of(NodeHost<?> host, String name) throws NodeError {
    if (Support.blank(name)) {
      return null;
    }
    FeedSignIn s = host.service(name, FeedSignIn.class);
    if (s == null) {
      throw new MustChange("There is no Feed sign-in service named '" + name + "'");
    }
    s.check();
    return s;
  }

  /** @throws NodeError in words if the service asks for two ways to sign in at once, or half of one */
  void check() throws NodeError {
    boolean basic = !Support.blank(user) || !Support.blank(password);
    boolean bearer = !Support.blank(token);
    boolean query = !Support.blank(queryName) || !Support.blank(queryValue);
    if (basic && (Support.blank(user) || Support.blank(password))) {
      throw new MustChange("The Feed sign-in service has a user name or a password but not both");
    }
    if (query && (Support.blank(queryName) || Support.blank(queryValue))) {
      throw new MustChange("The Feed sign-in service has a query parameter name or value but not both");
    }
    if (basic && bearer) {
      throw new MustChange("The Feed sign-in service has both a password and a bearer token: use one");
    }
  }

  /** Without the secrets: for anything printed. */
  @Override
  public String toString() {
    return "FeedSignIn[user=" + user + ", queryName=" + queryName + "]";
  }
}

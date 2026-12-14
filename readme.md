OVERVIEW  
For this project, we are looking at a system for handling bank accounts, as well as transfers of funds between them. As such an account must have:

&emsp;An identifier  
&emsp;Some amount of funds(Possibly 0, we assume no credit for this case)

And for some realism, we must have:

&emsp;A name  
&emsp;Authentication to ensure only the right user can use a given account  
&emsp;A history of transactions  

Authentication can be done in a variety of ways; for the purpose of this case, it will be considered out of scope and not be implemented, but one solution would be to have an integration with MitID or similar personal verification system.  

API CALLS  
Obligatory to the case are three API calls; these are:  
CREATE  
&emsp; Creates an account; for the implementation it is given an ID and a Name, and an amount of funds, minimum 0, defaulting to 0 funds if none provided.  
LIST  
&emsp; Lists all accounts; an additional parameterised call by ID is also available.  
TRANSFER  
&emsp; Transfers an amount of funds between two accounts, given ID of each, as well as an amount. Before attempting a transfer, it is checked both that the accounts exist, as well as funds are sufficient on the sending account. 

For the purpose of the case, just these 3 calls are logged. Logs are made containing:  
&emsp;Timestamp  
&emsp;Classname(for ease of debugging)  
&emsp;Error code(including 200)

All logs are stored in /logs/accounts.log; for the purpose of the case it is never stashed or rolled over, in a practical scenario something like a daily rollover would be preferable.

To be able to run them, the server must first be started. To do this, run the App class; this will start a process running on localhost, defaulting to port 8080. From here the endpoints are available at:  
&emsp;POST http://localhost:8080/api/accounts/create  
&emsp;POST http://localhost:8080/api/accounts/transfer  
&emsp;GET http://localhost:8080/api/accounts/list

Which can be easily accessed through the swagger, available at http://localhost:8080/swagger.  


PERSISTENCE
To have simple persistence for both testing and presenting purposes, a H2 database has been set up. The purpose is to store the two major subjects:  
&emsp;Accounts  
&emsp;Transfers

While there are certainly better options for long term persistence, this works as a POC.

OBSERVABILITY
A "Healthcheck" exists that simply returns a timestamp. It would then be an option to have a cronjob based script, that calls this endpoint frequently for the sole purpose of seeing that it is still running. Were the project to expand to multiple modules, it should rather calls individual healthchecks, that could then be gathered for an overview of application health.

AI USAGE  
Claude has been used liberally for most of the code; it has been used on a step by step basis, with technological choices made by me(IE. Jackson for serializing, Swagger/OpenAPI for API, JUnit for testing, H2 for persistence).  
Choices for API parameters have been explicitly chosen by me, including types. Every code change has been reviewed, manual changes performed in IntelliJ. Swagger page was generated.  
This markdown file has been solely written by me.
For this project, we are looking at a system for handling bank accounts, as well as transfers of funds between them. As such at its bones an account must have:

An identifier  
Some amount of funds(Possibly 0, we assume no credit for this case)

And for some realism, we must have:

A history of transactions  
Authentication to ensure only the right user can use a given account



Obligatory to the case are three API calls; more will be added for testing purposes. These are:  
CREATE  
&emsp; Creates an account   
LIST  
&emsp; Lists all accounts  
TRANSFER  
&emsp; Transfers an amount of funds between two accounts